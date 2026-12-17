package com.aero.glasscam.look

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LutTest {

    private fun sample(lut: Lut3D, r: Float, g: Float, b: Float): FloatArray =
        FloatArray(3).also { lut.sample(r, g, b, it) }

    @Test
    fun identityReturnsInput() {
        val lut = Lut3D.identity(17)
        for (v in listOf(0f, 0.1f, 0.37f, 0.5f, 0.93f, 1f)) {
            val o = sample(lut, v, 1f - v, v * 0.5f)
            assertEquals(v, o[0], 1e-5f)
            assertEquals(1f - v, o[1], 1e-5f)
            assertEquals(v * 0.5f, o[2], 1e-5f)
        }
    }

    @Test
    fun trilinearIsExactForLinearTransforms() {
        // Any affine per-channel map is reproduced exactly by trilinear interpolation.
        val lut = Lut3D.fromFunction(9) { c ->
            val r = c[0]
            c[0] = 0.2f + 0.5f * r; c[1] = 1f - c[1]; c[2] = 0.3f * c[2] + 0.4f * r
        }
        val o = sample(lut, 0.33f, 0.71f, 0.12f)
        assertEquals(0.2f + 0.5f * 0.33f, o[0], 1e-5f)
        assertEquals(1f - 0.71f, o[1], 1e-5f)
        assertEquals(0.3f * 0.12f + 0.4f * 0.33f, o[2], 1e-5f)
    }

    @Test
    fun inputsAreClamped() {
        val o = sample(Lut3D.identity(5), -1f, 2f, 0.5f)
        assertEquals(0f, o[0], 0f); assertEquals(1f, o[1], 0f); assertEquals(0.5f, o[2], 1e-6f)
    }

    @Test
    fun cubeRoundTrip() {
        val lut = BuiltInLuts.byId("golden")!!.lut
        val parsed = CubeParser.parse(CubeParser.write(lut, "Golden"))
        assertEquals("Golden", parsed.title)
        assertEquals(lut.size, parsed.lut.size)
        for (i in lut.data.indices) assertEquals(lut.data[i], parsed.lut.data[i], 1e-5f)
    }

    @Test
    fun parsesCommentsDomainAndRedFastestOrder() {
        val text = """
            # comment
            TITLE "Tiny"
            LUT_3D_SIZE 2
            DOMAIN_MIN 0 0 0
            DOMAIN_MAX 2 2 2
            0 0 0
            2 0 0   # red=1
            0 2 0
            2 2 0
            0 0 2
            2 0 2
            0 2 2
            2 2 2
        """.trimIndent()
        val r = CubeParser.parse(text)
        assertEquals("Tiny", r.title)
        val o = sample(r.lut, 1f, 0f, 0f)
        assertEquals(1f, o[0], 1e-6f); assertEquals(0f, o[1], 1e-6f); assertEquals(0f, o[2], 1e-6f)
        val m = sample(r.lut, 0.5f, 0.25f, 0.75f)
        assertEquals(0.5f, m[0], 1e-6f); assertEquals(0.25f, m[1], 1e-6f); assertEquals(0.75f, m[2], 1e-6f)
    }

    @Test
    fun rejectsBadFiles() {
        expectError("LUT_1D_SIZE 1024\n0 0 0") { it.contains("1D") }
        expectError("LUT_3D_SIZE 2\n0 0 0\n1 1 1") { it.contains("Expected 8") }
        expectError("0 0 0") { it.contains("before LUT_3D_SIZE") }
        expectError("LUT_3D_SIZE 2\n0 x 0") { it.contains("not a number") }
    }

    private fun expectError(text: String, check: (String) -> Boolean) {
        try {
            CubeParser.parse(text); fail("expected failure for: $text")
        } catch (e: CubeParser.CubeFormatException) {
            assertTrue("message was: ${e.message}", check(e.message ?: ""))
        }
    }

    @Test
    fun builtInsAreValidAndDistinct() {
        val probe = floatArrayOf(0.6f, 0.45f, 0.3f)
        val results = BuiltInLuts.all.map { look ->
            assertEquals(BuiltInLook.SIZE, look.lut.size)
            assertTrue(look.lut.data.all { it in 0f..1f })
            sample(look.lut, probe[0], probe[1], probe[2]).toList()
        }
        assertEquals("each built-in look should change a skin tone differently", results.size, results.toSet().size)
        assertEquals(BuiltInLuts.all.size, BuiltInLuts.all.map { it.id }.toSet().size)
    }

    @Test
    fun noirIsMonochrome() {
        val o = sample(BuiltInLuts.byId("noir")!!.lut, 0.9f, 0.2f, 0.4f)
        assertEquals(o[0], o[1], 1e-4f); assertEquals(o[1], o[2], 1e-4f)
    }
}
