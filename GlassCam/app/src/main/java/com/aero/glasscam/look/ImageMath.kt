package com.aero.glasscam.look

import kotlin.math.roundToInt

/** Pure pixel and geometry code for stills. ARGB_8888 ints, as Bitmap.getPixels returns them. */
object ImageMath {

    /** Centre crop rectangle (left, top, width, height) of a w x h image to aspect aw:ah. */
    fun centerCrop(w: Int, h: Int, aw: Int, ah: Int): IntArray {
        require(w > 0 && h > 0 && aw > 0 && ah > 0)
        val target = aw.toDouble() / ah
        val current = w.toDouble() / h
        return if (current > target) {
            val cw = (h * target).roundToInt().coerceIn(1, w)
            intArrayOf((w - cw) / 2, 0, cw, h)
        } else {
            val ch = (w / target).roundToInt().coerceIn(1, h)
            intArrayOf(0, (h - ch) / 2, w, ch)
        }
    }

    /**
     * Output size for a digicam style: the style's landscape size, turned to portrait when the
     * photo is portrait. Old cameras were 4:3, so the caller crops to 4:3 first.
     */
    fun digicamSize(photoW: Int, photoH: Int, style: DigicamStyle): Pair<Int, Int> =
        if (photoH > photoW) style.height to style.width else style.width to style.height

    /**
     * Applies LUT (mixed by [lutMix]), then [look] colour, vignette, chroma split and grain to the
     * rows [rowStart, rowEnd) of [src] (w x h), writing into [dst]. Thread-safe for disjoint rows.
     *
     * When [src] is a horizontal band of a taller image, pass the band's first row as [yOffset] and
     * the whole image height as [fullHeight] so the vignette and grain line up across bands.
     */
    fun process(
        src: IntArray, dst: IntArray, w: Int, h: Int,
        lut: Lut3D?, lutMix: Float, look: LookParams, seed: Int,
        rowStart: Int = 0, rowEnd: Int = h,
        yOffset: Int = 0, fullHeight: Int = h,
    ) {
        val c = FloatArray(3)
        val l = FloatArray(3)
        val shift = (look.chromaShift * w).roundToInt()
        val gradeNeeded = look != LookParams.NEUTRAL
        val inv = 1f / 255f
        for (y in rowStart until rowEnd) {
            val gy = y + yOffset
            val v = (gy + 0.5f) / fullHeight
            val row = y * w
            for (x in 0 until w) {
                val p = src[row + x]
                val a = p ushr 24
                if (shift != 0) {
                    val pr = src[row + (x + shift).coerceIn(0, w - 1)]
                    val pb = src[row + (x - shift).coerceIn(0, w - 1)]
                    c[0] = ((pr shr 16) and 0xFF) * inv
                    c[1] = ((p shr 8) and 0xFF) * inv
                    c[2] = (pb and 0xFF) * inv
                } else {
                    c[0] = ((p shr 16) and 0xFF) * inv
                    c[1] = ((p shr 8) and 0xFF) * inv
                    c[2] = (p and 0xFF) * inv
                }
                if (lut != null && lutMix > 0f) {
                    lut.sample(c[0], c[1], c[2], l)
                    c[0] += (l[0] - c[0]) * lutMix
                    c[1] += (l[1] - c[1]) * lutMix
                    c[2] += (l[2] - c[2]) * lutMix
                }
                if (gradeNeeded) {
                    LookMath.grade(c, look)
                    if (look.vignette > 0f) {
                        val vig = LookMath.vignette((x + 0.5f) / w, v, look.vignette)
                        c[0] *= vig; c[1] *= vig; c[2] *= vig
                    }
                    if (look.grain > 0f) {
                        val n = hash01(x, gy, seed) - 0.5f
                        c[0] += (n + 0.35f * (hash01(x, gy, seed + 1) - 0.5f)) * look.grain
                        c[1] += n * look.grain
                        c[2] += (n + 0.35f * (hash01(x, gy, seed + 2) - 0.5f)) * look.grain
                    }
                }
                dst[row + x] = (a shl 24) or (to8(c[0]) shl 16) or (to8(c[1]) shl 8) or to8(c[2])
            }
        }
    }

    private fun to8(v: Float): Int = (clamp01(v) * 255f + 0.5f).toInt()

    /** Deterministic 0..1 noise for pixel (x, y). Integer hash, the same family the GLSL uses. */
    fun hash01(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777215f
    }
}
