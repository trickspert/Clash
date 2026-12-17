package com.aero.glasscam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomMathTest {

    @Test
    fun ultraStopsIncludeUltraWide() {
        assertEquals(listOf(0.6f, 1f, 2f, 3f, 5f), ZoomMath.stops(0.6f, 100f))
    }

    @Test
    fun stopsFollowReportedRange() {
        assertEquals(listOf(1f, 2f, 3f, 5f, 10f), ZoomMath.stops(1f, 100f))
        assertEquals(listOf(1f, 2f), ZoomMath.stops(1f, 2.5f))
        assertEquals(listOf(1f), ZoomMath.stops(1f, 1f))
        assertEquals(listOf(0.5f, 1f, 2f, 3f, 5f), ZoomMath.stops(0.5f, 8f))
    }

    @Test
    fun activeIndexPicksLargestStopBelow() {
        val s = listOf(0.6f, 1f, 2f, 3f, 5f)
        assertEquals(0, ZoomMath.activeIndex(s, 0.6f))
        assertEquals(0, ZoomMath.activeIndex(s, 0.8f))
        assertEquals(1, ZoomMath.activeIndex(s, 1f))
        assertEquals(2, ZoomMath.activeIndex(s, 2.4f))
        assertEquals(4, ZoomMath.activeIndex(s, 30f))
    }

    @Test
    fun labels() {
        assertEquals(".6", ZoomMath.label(0.6f, false))
        assertEquals("0.6×", ZoomMath.label(0.6f, true))
        assertEquals("1×", ZoomMath.label(1.0f, true))
        assertEquals("2.4×", ZoomMath.label(2.43f, true))
        assertEquals("5", ZoomMath.label(5f, false))
    }

    @Test
    fun interpolationIsLogarithmicAndHitsEnds() {
        assertEquals(1f, ZoomMath.interpolate(1f, 4f, 0f), 1e-5f)
        assertEquals(4f, ZoomMath.interpolate(1f, 4f, 1f), 1e-4f)
        // halfway in time is the geometric mean, not the arithmetic one
        assertEquals(2f, ZoomMath.interpolate(1f, 4f, 0.5f), 1e-4f)
    }

    @Test
    fun interpolationIsMonotonic() {
        var prev = 0f
        for (i in 0..100) {
            val z = ZoomMath.interpolate(0.6f, 5f, i / 100f)
            assertTrue(z >= prev)
            prev = z
        }
    }

    @Test
    fun dialRoundTrip() {
        for (z in listOf(0.6f, 1f, 3f, 10f, 100f)) {
            assertEquals(z, ZoomMath.dialToZoom(ZoomMath.zoomToDial(z, 0.6f, 100f), 0.6f, 100f), z * 1e-4f)
        }
    }

    @Test
    fun crossedStop() {
        val s = listOf(0.6f, 1f, 3f)
        assertTrue(ZoomMath.crossedStop(0.9f, 1.1f, s))
        assertTrue(ZoomMath.crossedStop(3.2f, 2.9f, s))
        assertFalse(ZoomMath.crossedStop(1.1f, 2.9f, s))
        assertFalse(ZoomMath.crossedStop(1f, 1f, s))
    }
}
