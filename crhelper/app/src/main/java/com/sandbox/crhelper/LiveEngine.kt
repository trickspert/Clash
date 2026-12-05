package com.sandbox.crhelper

import android.content.Context
import com.sandbox.crhelper.deck.Deck
import com.sandbox.crhelper.deck.DeckContextRepository
import com.sandbox.crhelper.deck.DeckDb
import com.sandbox.crhelper.decision.DecisionEngine
import com.sandbox.crhelper.decision.EngineSnapshot
import com.sandbox.crhelper.decision.Placement
import com.sandbox.crhelper.ui.Prefs
import com.sandbox.crhelper.vision.FrameState
import com.sandbox.crhelper.vision.RectN
import com.sandbox.crhelper.vision.ScreenLayout
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicBoolean

data class EngineOutput(
    val frame: FrameState,
    val placement: Placement,
    val snapshot: EngineSnapshot?,
    val deck: Deck,
)

enum class RunState { IDLE, CAPTURE, SYNTHETIC }

/**
 * Process-wide hub between the capture service (producer), the decision engine and the overlay
 * (consumer). All state lives in flows so the services and the settings UI can observe it.
 */
object LiveEngine {
    @Volatile private var db: DeckDb? = null
    @Volatile private var layout: ScreenLayout? = null
    private var engine: DecisionEngine? = null
    private var deck: Deck? = null

    val output = MutableStateFlow<EngineOutput?>(null)
    val overlayVisible = MutableStateFlow(true)
    val runState = MutableStateFlow(RunState.IDLE)
    val lastError = MutableStateFlow<String?>(null)

    /** Normalised screen rects covered by our own overlay; vision ignores detections inside them. */
    @Volatile var overlayMasks: List<RectN> = emptyList()

    /** Set by the "Dump frame" notification action; the capture service saves the next frame. */
    val dumpRequested = AtomicBoolean(false)

    fun db(ctx: Context): DeckDb = db ?: synchronized(this) {
        db ?: DeckContextRepository(ctx.applicationContext).load().also { db = it }
    }

    fun layout(ctx: Context): ScreenLayout = layout ?: synchronized(this) {
        layout ?: DeckContextRepository(ctx.applicationContext).loadOverridable("layout.json", ScreenLayout::parse)
            .also { layout = it }
    }

    @Synchronized
    fun startMatch(ctx: Context): Deck {
        val d = db(ctx)
        val selected = d.deck(Prefs(ctx).deckId) ?: d.decks.first()
        deck = selected
        engine = DecisionEngine(d)
        output.value = null
        lastError.value = null
        return selected
    }

    @Synchronized
    fun currentDeck(): Deck? = deck

    @Synchronized
    fun onFrame(frame: FrameState): EngineOutput? {
        val e = engine ?: return null
        val d = deck ?: return null
        val p = e.recommend(frame, d)
        val out = EngineOutput(frame, p, e.lastSnapshot, d)
        output.value = out
        return out
    }

    @Synchronized
    fun stopMatch() {
        engine = null
        deck = null
        output.value = null
        runState.value = RunState.IDLE
    }
}
