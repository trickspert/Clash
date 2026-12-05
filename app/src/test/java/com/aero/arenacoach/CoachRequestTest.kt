package com.aero.arenacoach

import com.aero.arenacoach.analysis.CoachClient
import com.aero.arenacoach.analysis.ExtractedFrame
import com.aero.arenacoach.analysis.buildParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoachRequestTest {
    @Test fun requestCarriesModelSchemaFramesAndFallback() {
        val tmp = File.createTempFile("frame", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
        val frames = listOf(ExtractedFrame(0, 1.0, false, tmp), ExtractedFrame(1, 30.0, true, tmp))
        val p = buildParams(frames, "Card A, Card B", "lost left lane", 180.0)
        val body = p._body()
        assertEquals(CoachClient.MODEL, body.model().asString())
        assertEquals(16000L, body.maxTokens())
        val json = com.anthropic.core.jsonMapper().writeValueAsString(body)
        assertTrue(json, json.contains("\"fallbacks\":\"default\""))
        assertTrue(json.contains("\"key_moments\""))
        assertTrue(json.contains("\"additionalProperties\":false"))
        assertTrue(json.contains("NEAR A MOMENT THE PLAYER MARKED"))
        assertEquals(2, Regex("\"type\":\"image\"").findAll(json).count())
        assertTrue(p._headers().values("anthropic-beta").joinToString().contains("server-side-fallback-2026-07-01"))
    }
}
