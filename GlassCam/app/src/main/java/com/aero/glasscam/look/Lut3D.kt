package com.aero.glasscam.look

import kotlin.math.floor

/**
 * A 3D colour lookup table. Values are RGB triplets in 0..1, laid out like a .cube file:
 * red changes fastest, then green, then blue. `index = ((b * size + g) * size + r) * 3`.
 *
 * Pure Kotlin so it can be unit-tested on the JVM. The GL preview uploads [data] as a
 * GL_RGB16F 3D texture with linear filtering, which is the same trilinear interpolation
 * that [sample] does on the CPU for stills.
 */
class Lut3D(val size: Int, val data: FloatArray) {
    init {
        require(size in 2..256) { "LUT size $size out of range" }
        require(data.size == size * size * size * 3) {
            "LUT data has ${data.size} floats, expected ${size * size * size * 3}"
        }
    }

    /** Trilinear lookup. Inputs are clamped to 0..1. Writes RGB into [out] (size >= 3). */
    fun sample(r: Float, g: Float, b: Float, out: FloatArray) {
        val n1 = (size - 1).toFloat()
        val fr = clamp01(r) * n1
        val fg = clamp01(g) * n1
        val fb = clamp01(b) * n1
        val r0 = floor(fr).toInt().coerceAtMost(size - 2)
        val g0 = floor(fg).toInt().coerceAtMost(size - 2)
        val b0 = floor(fb).toInt().coerceAtMost(size - 2)
        val dr = fr - r0
        val dg = fg - g0
        val db = fb - b0
        for (ch in 0 until 3) {
            val c000 = at(r0, g0, b0, ch)
            val c100 = at(r0 + 1, g0, b0, ch)
            val c010 = at(r0, g0 + 1, b0, ch)
            val c110 = at(r0 + 1, g0 + 1, b0, ch)
            val c001 = at(r0, g0, b0 + 1, ch)
            val c101 = at(r0 + 1, g0, b0 + 1, ch)
            val c011 = at(r0, g0 + 1, b0 + 1, ch)
            val c111 = at(r0 + 1, g0 + 1, b0 + 1, ch)
            val c00 = c000 + (c100 - c000) * dr
            val c10 = c010 + (c110 - c010) * dr
            val c01 = c001 + (c101 - c001) * dr
            val c11 = c011 + (c111 - c011) * dr
            val c0 = c00 + (c10 - c00) * dg
            val c1 = c01 + (c11 - c01) * dg
            out[ch] = c0 + (c1 - c0) * db
        }
    }

    private fun at(r: Int, g: Int, b: Int, ch: Int): Float = data[((b * size + g) * size + r) * 3 + ch]

    companion object {
        /** Builds a LUT by running [transform] on every lattice point. [transform] edits rgb in place. */
        fun fromFunction(size: Int, transform: (FloatArray) -> Unit): Lut3D {
            val data = FloatArray(size * size * size * 3)
            val c = FloatArray(3)
            val n1 = (size - 1).toFloat()
            var i = 0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                c[0] = r / n1; c[1] = g / n1; c[2] = b / n1
                transform(c)
                data[i++] = clamp01(c[0]); data[i++] = clamp01(c[1]); data[i++] = clamp01(c[2])
            }
            return Lut3D(size, data)
        }

        fun identity(size: Int = 17): Lut3D = fromFunction(size) { }
    }
}

internal fun clamp01(x: Float): Float = if (x < 0f) 0f else if (x > 1f) 1f else x
