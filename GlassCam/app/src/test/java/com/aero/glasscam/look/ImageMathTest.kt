package com.aero.glasscam.look

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageMathTest {

    @Test
    fun centerCropTo4by3AndSquare() {
        assertArrayEquals(intArrayOf(0, 0, 4000, 3000), ImageMath.centerCrop(4000, 3000, 4, 3))
        assertArrayEquals(intArrayOf(500, 0, 3000, 3000), ImageMath.centerCrop(4000, 3000, 1, 1))
        // 16:9 frame cropped to 4:3
        assertArrayEquals(intArrayOf(240, 0, 1440, 1080), ImageMath.centerCrop(1920, 1080, 4, 3))
        // portrait 3:4 -> 1:1
        assertArrayEquals(intArrayOf(0, 500, 3000, 3000), ImageMath.centerCrop(3000, 4000, 1, 1))
    }

    @Test
    fun digicamSizeFollowsOrientation() {
        assertEquals(640 to 480, ImageMath.digicamSize(4000, 3000, DigicamStyle.FLIP_PHONE_VGA))
        assertEquals(480 to 640, ImageMath.digicamSize(3000, 4000, DigicamStyle.FLIP_PHONE_VGA))
    }

    @Test
    fun neutralProcessingIsLossless() {
        val src = IntArray(64) { (0xFF shl 24) or (it * 4 shl 16) or (255 - it * 3 shl 8) or (it * 2) }
        val dst = IntArray(src.size)
        ImageMath.process(src, dst, 8, 8, null, 0f, LookParams.NEUTRAL, 1)
        assertArrayEquals(src, dst)
        ImageMath.process(src, dst, 8, 8, Lut3D.identity(17), 1f, LookParams.NEUTRAL, 1)
        for (i in src.indices) {
            for (shift in intArrayOf(0, 8, 16)) {
                val d = ((src[i] shr shift) and 0xFF) - ((dst[i] shr shift) and 0xFF)
                assertTrue("identity LUT changed pixel $i by $d", kotlin.math.abs(d) <= 1)
            }
        }
    }

    @Test
    fun lutMixZeroIgnoresLut() {
        val src = IntArray(16) { 0xFF336699.toInt() }
        val dst = IntArray(16)
        ImageMath.process(src, dst, 4, 4, BuiltInLuts.byId("noir")!!.lut, 0f, LookParams.NEUTRAL, 1)
        assertArrayEquals(src, dst)
    }

    @Test
    fun rowRangesComposeToFullImage() {
        val w = 37; val h = 23
        val src = IntArray(w * h) { (0xFF shl 24) or (it * 2654435761L.toInt() and 0xFFFFFF) }
        val full = IntArray(src.size)
        val split = IntArray(src.size)
        val look = DigicamStyle.WEBCAM_240.look
        val lut = BuiltInLuts.byId("golden")!!.lut
        ImageMath.process(src, full, w, h, lut, 0.8f, look, 42)
        ImageMath.process(src, split, w, h, lut, 0.8f, look, 42, 0, 10)
        ImageMath.process(src, split, w, h, lut, 0.8f, look, 42, 10, h)
        assertArrayEquals(full, split)
    }

    @Test
    fun bandsWithOffsetMatchWholeImage() {
        val w = 29; val h = 31
        val src = IntArray(w * h) { (0xFF shl 24) or (it * 40503 and 0xFFFFFF) }
        val whole = IntArray(src.size)
        val look = DigicamStyle.CCD_2003.look
        ImageMath.process(src, whole, w, h, null, 0f, look, 9)
        val banded = IntArray(src.size)
        var y0 = 0
        while (y0 < h) {
            val bh = minOf(8, h - y0)
            val bandSrc = src.copyOfRange(y0 * w, (y0 + bh) * w)
            val bandDst = IntArray(bandSrc.size)
            ImageMath.process(bandSrc, bandDst, w, bh, null, 0f, look, 9, yOffset = y0, fullHeight = h)
            bandDst.copyInto(banded, y0 * w)
            y0 += bh
        }
        assertArrayEquals(whole, banded)
    }

    @Test
    fun alphaIsPreservedAndVignetteDarkensCorners() {
        val w = 41; val h = 41
        val src = IntArray(w * h) { 0x80C0C0C0.toInt() }
        val dst = IntArray(src.size)
        ImageMath.process(src, dst, w, h, null, 0f, LookParams(vignette = 0.6f), 0)
        assertEquals(0x80, dst[0] ushr 24)
        val corner = dst[0] and 0xFF
        val centre = dst[(h / 2) * w + w / 2] and 0xFF
        assertTrue("corner $corner should be darker than centre $centre", corner < centre - 40)
    }

    @Test
    fun gradeMatchesHandComputedValues() {
        val c = floatArrayOf(0.5f, 0.5f, 0.5f)
        LookMath.grade(c, LookParams(exposure = 1f))
        assertEquals(1f, c[0], 1e-6f)
        val d = floatArrayOf(0.25f, 0.5f, 0.75f)
        LookMath.grade(d, LookParams(saturation = 0f))
        val l = LookMath.luma(0.25f, 0.5f, 0.75f)
        assertEquals(l, d[0], 1e-6f); assertEquals(l, d[2], 1e-6f)
        val e = floatArrayOf(0f, 0f, 0f)
        LookMath.grade(e, LookParams(blackLift = 0.1f))
        assertEquals(0.1f, e[1], 1e-6f)
    }

    @Test
    fun hashIsInRangeAndVaries() {
        val values = (0 until 1000).map { ImageMath.hash01(it, it * 7, 3) }
        assertTrue(values.all { it in 0f..1f })
        assertTrue(values.average() in 0.4..0.6)
    }
}
