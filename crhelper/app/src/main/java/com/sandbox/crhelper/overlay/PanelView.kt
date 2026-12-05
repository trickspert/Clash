package com.sandbox.crhelper.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.sandbox.crhelper.EngineOutput
import com.sandbox.crhelper.deck.Action
import com.sandbox.crhelper.deck.DeckDb
import java.util.Locale

/**
 * Small touchable status panel. Drag by the header, resize with the bottom-right handle.
 * Callbacks report geometry changes so the service can move the window and persist it.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility", "SetTextI18n")
class PanelView(
    context: Context,
    private val db: DeckDb,
    private val onMove: (dx: Int, dy: Int, done: Boolean) -> Unit,
    private val onResize: (dw: Int, dh: Int, done: Boolean) -> Unit,
    private val onToggleGuide: () -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(context) {

    private val d = resources.displayMetrics.density
    private val title = TextView(context)
    private val body = TextView(context)

    init {
        background = GradientDrawable().apply {
            setColor(Color.argb(200, 20, 24, 40)); cornerRadius = 12 * d; setStroke((1 * d).toInt(), Color.argb(120, 255, 255, 255))
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((10 * d).toInt(), (6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt())
        }
        title.apply { setTextColor(Color.WHITE); textSize = 13f; text = "CR Helper"; isSingleLine = true }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(button("◐") { onToggleGuide() })
        header.addView(button("✕") { onClose() })
        dragWith(header) { dx, dy, done -> onMove(dx, dy, done) }

        body.apply {
            setTextColor(Color.rgb(220, 225, 240)); textSize = 12f
            setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (10 * d).toInt())
        }
        column.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        column.addView(body, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val handle = View(context).apply {
            background = GradientDrawable().apply { setColor(Color.argb(160, 255, 255, 255)); cornerRadius = 3 * d }
        }
        val hs = (18 * d).toInt()
        addView(handle, LayoutParams(hs, hs, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, (3 * d).toInt(), (3 * d).toInt()) })
        dragWith(handle) { dx, dy, done -> onResize(dx, dy, done) }

        body.text = "Waiting for frames…"
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label; setTextColor(Color.WHITE); textSize = 16f
        setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0)
        setOnClickListener { onClick() }
    }

    private fun dragWith(v: View, cb: (Int, Int, Boolean) -> Unit) {
        var lastX = 0f; var lastY = 0f
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.rawX; lastY = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    cb((e.rawX - lastX).toInt(), (e.rawY - lastY).toInt(), false)
                    lastX = e.rawX; lastY = e.rawY; true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { cb(0, 0, true); true }
                else -> false
            }
        }
    }

    fun update(o: EngineOutput?, guideVisible: Boolean) {
        if (o == null) { title.text = "CR Helper · idle"; return }
        val p = o.placement
        val s = o.snapshot
        val f = o.frame
        title.text = "${p.mode.name.replace('_', ' ')} · ${o.deck.name}" + if (guideVisible) "" else " (guide hidden)"
        val what = if (p.action == Action.WAIT || p.card == null) "WAIT" else
            "${p.action}: ${db.card(p.card)?.name ?: p.card} → (${p.tileX}, ${p.tileY})" +
                (if (p.placeInMs > 0) " in %.1fs".format(Locale.US, p.placeInMs / 1000f) else " now")
        val totalMs = f.timings.totalMs + p.decideMs
        body.text = buildString {
            appendLine(what)
            appendLine(p.reason)
            append("Elixir ").append(f.elixir?.let { "%.1f".format(Locale.US, it) } ?: "?")
            append(" · enemy ≈").append(s?.let { "%.1f".format(Locale.US, it.enemyElixir) } ?: "?")
            append(" · spent Δ ").append(s?.let { "%+.0f".format(Locale.US, it.spendBalance) } ?: "?").appendLine()
            append("conf %.0f%% · %.0f ms".format(Locale.US, p.confidence * 100, totalMs))
            append(" (det %.0f ocr %.0f dec %.1f)".format(Locale.US, f.timings.detectMs, f.timings.ocrMs, p.decideMs))
            if (f.notes.isNotEmpty()) append("\n⚠ ").append(f.notes.joinToString("; "))
        }
    }
}
