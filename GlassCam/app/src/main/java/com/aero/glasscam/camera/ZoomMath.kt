package com.aero.glasscam.camera

import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** Pure zoom maths: lens stop buttons, labels, log-space animation and the zoom dial mapping. */
object ZoomMath {

    /** Preset buttons the Ultra layout uses, filtered to what the bound camera reports. */
    private val PRESETS = floatArrayOf(1f, 2f, 3f, 5f, 10f)
    private const val MAX_BUTTONS = 5

    /**
     * Buttons for a camera with zoom range [min, max]. When min < 1 (ultra-wide reachable through
     * the logical camera) it becomes the first button, e.g. 0.6.
     */
    fun stops(min: Float, max: Float): List<Float> {
        if (max <= 0f) return listOf(1f)
        val out = ArrayList<Float>()
        if (min < 0.95f) out += roundStop(min)
        for (p in PRESETS) if (p >= min - 1e-3f && p <= max + 1e-3f) out += p
        if (out.isEmpty()) out += min
        return out.take(MAX_BUTTONS)
    }

    private fun roundStop(v: Float): Float = (v * 10f).roundToInt() / 10f

    /** Index of the button that owns [zoom]: the largest stop not above it. */
    fun activeIndex(stops: List<Float>, zoom: Float): Int {
        var idx = 0
        for (i in stops.indices) if (zoom >= stops[i] - 0.05f) idx = i
        return idx
    }

    /** "0.6", "1", "2.4" ... the iOS-style button text; [active] adds the "x". */
    fun label(zoom: Float, active: Boolean): String {
        val rounded = (zoom * 10f).roundToInt() / 10f
        val txt = if (abs(rounded - rounded.roundToInt()) < 0.05f) rounded.roundToInt().toString()
        else String.format(Locale.US, "%.1f", rounded)
        val short = if (!active && txt.startsWith("0.")) txt.substring(1) else txt
        return if (active) "$short×" else short
    }

    /** Ease in-out cubic. */
    fun ease(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - ((-2f * x + 2f).let { it * it * it }) / 2f
    }

    /**
     * Zoom at progress [t] of an animation from [from] to [to]. Interpolates in log space so a
     * 1x->5x move feels as even as 0.6x->1x (zoom is multiplicative to the eye).
     */
    fun interpolate(from: Float, to: Float, t: Float): Float {
        val a = ln(from.coerceAtLeast(0.01f))
        val b = ln(to.coerceAtLeast(0.01f))
        return exp(a + (b - a) * ease(t))
    }

    /** Dial position 0..1 -> zoom, log scale over [min, max]. */
    fun dialToZoom(pos: Float, min: Float, max: Float): Float {
        val p = pos.coerceIn(0f, 1f)
        return exp(ln(min) + (ln(max) - ln(min)) * p)
    }

    fun zoomToDial(zoom: Float, min: Float, max: Float): Float {
        if (max <= min) return 0f
        return ((ln(zoom.coerceIn(min, max)) - ln(min)) / (ln(max) - ln(min))).coerceIn(0f, 1f)
    }

    /** True when going from [prev] to [cur] crosses (or lands on) one of [stops]: haptic tick. */
    fun crossedStop(prev: Float, cur: Float, stops: List<Float>): Boolean {
        if (prev == cur) return false
        val lo = minOf(prev, cur)
        val hi = maxOf(prev, cur)
        return stops.any { it > lo && it <= hi }
    }
}
