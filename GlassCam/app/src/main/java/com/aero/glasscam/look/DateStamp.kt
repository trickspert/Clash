package com.aero.glasscam.look

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.util.Calendar

/**
 * The orange LED-style date stamp of 2000s compacts ("'07 12 17"), drawn with seven-segment
 * paths so no font file is needed. Used for the burned-in stamp and the live viewfinder overlay.
 */
object DateStamp {

    /** Stamp text in the classic 'YY MM DD order. */
    fun text(cal: Calendar = Calendar.getInstance()): String {
        val yy = cal.get(Calendar.YEAR) % 100
        val mm = cal.get(Calendar.MONTH) + 1
        val dd = cal.get(Calendar.DAY_OF_MONTH)
        return String.format(java.util.Locale.US, "'%02d %2d %2d", yy, mm, dd)
    }

    // Segments: a top, b top-right, c bottom-right, d bottom, e bottom-left, f top-left, g middle.
    private val DIGITS = arrayOf(
        "abcdef", "bc", "abdeg", "abcdg", "bcfg", "acdfg", "acdefg", "abc", "abcdefg", "abcdfg",
    )

    /** Width of [text] at digit height [h]. */
    fun measure(text: String, h: Float): Float = text.sumOf { advance(it, h).toDouble() }.toFloat()

    private fun advance(ch: Char, h: Float): Float = when (ch) {
        '\'' -> h * 0.28f
        ' ' -> h * 0.40f
        else -> h * 0.70f
    }

    /**
     * Draws the stamp in the bottom-right corner of a [w] x [h] canvas, sized relative to the
     * image so it looks the same at 320x240 and at 5MP.
     */
    fun drawCorner(canvas: Canvas, w: Int, h: Int, color: Int, text: String = text()) {
        val digitH = (minOf(w, h) * 0.055f).coerceAtLeast(7f)
        val margin = minOf(w, h) * 0.045f
        val width = measure(text, digitH)
        draw(canvas, w - margin - width, h - margin - digitH, digitH, color, text)
    }

    /** Draws [text] with its top-left at (x, y) and digit height [h]: soft glow, then crisp core. */
    fun draw(canvas: Canvas, x: Float, y: Float, h: Float, color: Int, text: String) {
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            alpha = 150
            maskFilter = BlurMaskFilter(h * 0.18f, BlurMaskFilter.Blur.NORMAL)
        }
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.save()
        canvas.translate(x, y)
        canvas.skew(-0.08f, 0f) // the slight italic of LED displays
        for (paint in arrayOf(glow, core)) {
            var cx = 0f
            for (ch in text) {
                drawChar(canvas, ch, cx, h, paint)
                cx += advance(ch, h)
            }
        }
        canvas.restore()
    }

    private fun drawChar(canvas: Canvas, ch: Char, x: Float, h: Float, paint: Paint) {
        val t = h * 0.12f
        val w = h * 0.52f
        if (ch == '\'') {
            canvas.drawRoundRect(RectF(x + t * 0.5f, 0f, x + t * 1.4f, h * 0.30f), t * 0.4f, t * 0.4f, paint)
            return
        }
        val d = ch.digitToIntOrNull() ?: return
        val segs = DIGITS[d]
        val gap = t * 0.18f
        val mid = h / 2f
        val r = t * 0.45f
        for (s in segs) {
            val rect = when (s) {
                'a' -> RectF(x + t, 0f, x + w - t, t)
                'b' -> RectF(x + w - t, t + gap, x + w, mid - gap)
                'c' -> RectF(x + w - t, mid + gap, x + w, h - t - gap)
                'd' -> RectF(x + t, h - t, x + w - t, h)
                'e' -> RectF(x, mid + gap, x + t, h - t - gap)
                'f' -> RectF(x, t + gap, x + t, mid - gap)
                'g' -> RectF(x + t, mid - t / 2f, x + w - t, mid + t / 2f)
                else -> continue
            }
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}
