package com.sandbox.crhelper.vision

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Identifies the 4 hand cards by normalised cross-correlation against card art templates
 * `assets/cards/<card_id>.png` (crop them from a frame dump of your own device: same size and
 * framing as a hand slot). Only the selected deck's 8 cards are candidates. Cards without a
 * template stay unknown; the engine then treats the hand as unknown and lowers confidence.
 */
class CardMatcher(private val context: Context) : AutoCloseable {
    companion object {
        private const val TAG = "CardMatcher"
        private val SIZE = Size(64.0, 80.0)
        const val MIN_SCORE = 0.55
    }

    private var deckKey: List<String> = emptyList()
    private val templates = HashMap<String, Mat>()
    private val slotGray = Mat()
    private val slotSmall = Mat()
    private val result = Mat()

    val templateCount get() = templates.size

    fun loadDeck(cards: List<String>) {
        if (cards == deckKey) return
        templates.values.forEach { it.release() }
        templates.clear()
        deckKey = cards
        for (id in cards) {
            try {
                val bmp = context.assets.open("cards/$id.png").use { BitmapFactory.decodeStream(it) } ?: continue
                val rgba = Mat()
                Utils.bitmapToMat(bmp, rgba)
                val gray = Mat()
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
                val small = Mat()
                Imgproc.resize(gray, small, SIZE, 0.0, 0.0, Imgproc.INTER_AREA)
                templates[id] = small
                rgba.release(); gray.release(); bmp.recycle()
            } catch (_: java.io.IOException) {
                // No template for this card.
            }
        }
        Log.i(TAG, "templates for ${templates.size}/${cards.size} deck cards")
    }

    /** [slots] are RGBA sub-mats of the frame, left to right. */
    fun match(slots: List<Mat>): List<String?> {
        if (templates.isEmpty()) return List(slots.size) { null }
        // score[slot][card]
        val scores = slots.map { slot ->
            Imgproc.cvtColor(slot, slotGray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.resize(slotGray, slotSmall, SIZE, 0.0, 0.0, Imgproc.INTER_AREA)
            templates.mapValues { (_, t) ->
                Imgproc.matchTemplate(slotSmall, t, result, Imgproc.TM_CCOEFF_NORMED)
                Core.minMaxLoc(result).maxVal
            }
        }
        // Greedy unique assignment: a card is in hand at most once.
        val out = arrayOfNulls<String>(slots.size)
        val pairs = scores.flatMapIndexed { i, m -> m.map { (id, s) -> Triple(i, id, s) } }
            .filter { it.third >= MIN_SCORE }.sortedByDescending { it.third }
        val used = HashSet<String>()
        for ((slot, id, _) in pairs) {
            if (out[slot] != null || id in used) continue
            out[slot] = id; used += id
        }
        return out.toList()
    }

    override fun close() {
        templates.values.forEach { it.release() }
        templates.clear()
        slotGray.release(); slotSmall.release(); result.release()
    }
}
