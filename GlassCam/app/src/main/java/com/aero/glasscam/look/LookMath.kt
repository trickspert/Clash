package com.aero.glasscam.look

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Per-pixel grading parameters applied after the LUT. The GLSL in `gl/LookShaders.kt`
 * mirrors [LookMath.grade] line for line, so the live preview matches the saved photo.
 */
data class LookParams(
    /** Exposure in stops. */
    val exposure: Float = 0f,
    /** -1 cool (blue) .. +1 warm (amber). */
    val warmth: Float = 0f,
    /** -1 green .. +1 magenta. */
    val tint: Float = 0f,
    /** Linear gain before the curve; above 1 clips highlights like an old small sensor. */
    val highlightGain: Float = 1f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    /** Raises the black point (faded / washed out). */
    val blackLift: Float = 0f,
    /** Lowers the white point. */
    val whiteCut: Float = 0f,
    /** 0..1 corner darkening. */
    val vignette: Float = 0f,
    /** 0..~0.1 noise amplitude. */
    val grain: Float = 0f,
    /** Red/blue channel split as a fraction of image width (lens chromatic aberration). */
    val chromaShift: Float = 0f,
    /** 0..1 lens softness / smear (applied as a down-up resample on stills, 4-tap blur in GL). */
    val softness: Float = 0f,
) {
    val isNeutral: Boolean get() = this == NEUTRAL

    companion object {
        val NEUTRAL = LookParams()
    }
}

object LookMath {

    fun luma(r: Float, g: Float, b: Float): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    /** Colour operations of [LookParams], in place on c = [r, g, b] (0..1 in, 0..1 out). */
    fun grade(c: FloatArray, p: LookParams) {
        val e = 2f.pow(p.exposure) * p.highlightGain
        var r = c[0] * e * (1f + 0.10f * p.warmth)
        var g = c[1] * e * (1f - 0.08f * p.tint)
        var b = c[2] * e * (1f - 0.10f * p.warmth)
        r = clamp01(r); g = clamp01(g); b = clamp01(b)

        r = (r - 0.5f) * p.contrast + 0.5f
        g = (g - 0.5f) * p.contrast + 0.5f
        b = (b - 0.5f) * p.contrast + 0.5f

        val l = luma(r, g, b)
        r = l + (r - l) * p.saturation
        g = l + (g - l) * p.saturation
        b = l + (b - l) * p.saturation

        val span = 1f - p.blackLift - p.whiteCut
        c[0] = clamp01(p.blackLift + clamp01(r) * span)
        c[1] = clamp01(p.blackLift + clamp01(g) * span)
        c[2] = clamp01(p.blackLift + clamp01(b) * span)
    }

    /** Multiplier for corner darkening at normalised position (u, v) in 0..1. */
    fun vignette(u: Float, v: Float, amount: Float): Float {
        if (amount <= 0f) return 1f
        val dx = u - 0.5f
        val dy = v - 0.5f
        val d = sqrt(dx * dx + dy * dy) * 1.41421356f
        return 1f - amount * smoothstep(0.35f, 1.0f, d)
    }

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = clamp01((x - e0) / (e1 - e0))
        return t * t * (3f - 2f * t)
    }

    fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    // ---- helpers used to build the built-in LUTs ----

    /** Pushes shadows toward [sh] and highlights toward [hi] (offsets, roughly -0.1..0.1). */
    fun splitTone(c: FloatArray, sh: FloatArray, hi: FloatArray) {
        val l = luma(c[0], c[1], c[2])
        val ws = (1f - l) * (1f - l)
        val wh = l * l
        for (i in 0 until 3) c[i] = clamp01(c[i] + sh[i] * ws + hi[i] * wh)
    }

    /** Blends each channel toward a smoothstep S-curve. k = 0 none, 1 full. */
    fun sCurve(c: FloatArray, k: Float) {
        for (i in 0 until 3) {
            val x = c[i]
            c[i] = mix(x, x * x * (3f - 2f * x), k)
        }
    }

    /** Film-like highlight shoulder: keeps 0 and 1 fixed, compresses the top end. */
    fun shoulder(c: FloatArray, k: Float) {
        for (i in 0 until 3) {
            val x = c[i]
            c[i] = x * (1f + k) / (1f + k * x)
        }
    }

    fun toMono(c: FloatArray, wr: Float, wg: Float, wb: Float) {
        val m = clamp01(c[0] * wr + c[1] * wg + c[2] * wb)
        c[0] = m; c[1] = m; c[2] = m
    }
}
