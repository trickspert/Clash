package com.aero.arenacoach

import com.aero.arenacoach.analysis.Report
import com.aero.arenacoach.record.RecordMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordMathTest {

    @Test fun fitRecordSize_scalesPortraitPhoneTo720AndAlignsTo16() {
        val s = RecordMath.fitRecordSize(1080, 2400)
        assertEquals(720, s.width)
        assertEquals(1600, s.height)
        assertEquals(0, s.width % 16); assertEquals(0, s.height % 16)
    }

    @Test fun fitRecordSize_keepsSmallScreensAndAligns() {
        val s = RecordMath.fitRecordSize(600, 1000)
        assertEquals(592, s.width); assertEquals(992, s.height)
    }

    @Test fun planSamples_respectsBudgetSpacingAndOrder() {
        val plan = RecordMath.planSamples(180.0, listOf(30.0, 31.0, 120.0), maxFrames = 20)
        assertTrue(plan.size <= 20)
        assertEquals(plan.sortedBy { it.timeSec }, plan)
        for (i in 1 until plan.size) assertTrue(plan[i].timeSec - plan[i - 1].timeSec >= 1.0)
        assertTrue(plan.all { it.timeSec in 0.0..180.0 })
        // frames around the 120s mark exist and are flagged
        assertTrue(plan.any { it.nearMark && it.timeSec in 115.0..122.0 })
    }

    @Test fun planSamples_markNearStartIsClamped() {
        val plan = RecordMath.planSamples(60.0, listOf(1.0), maxFrames = 10)
        assertTrue(plan.first().timeSec >= 0.0)
        assertTrue(plan.any { it.nearMark })
    }

    @Test fun planSamples_emptyForZeroDuration() {
        assertTrue(RecordMath.planSamples(0.0, listOf(5.0)).isEmpty())
    }

    @Test fun planSamples_ignoresMarksOutsideVideo() {
        val plan = RecordMath.planSamples(60.0, listOf(500.0), maxFrames = 10)
        assertTrue(plan.none { it.nearMark })
        assertEquals(10, plan.size)
    }

    @Test fun formatClock() {
        assertEquals("0:00", RecordMath.formatClock(0.0))
        assertEquals("3:05", RecordMath.formatClock(185.2))
    }

    @Test fun report_parsesSchemaShapedJson() {
        val json = """
          {"summary":"s","result_guess":"loss","player_deck_seen":["A"],"opponent_deck_seen":["B","C"],
           "key_moments":[{"frame_index":3,"time_sec":42.5,"severity":"critical","what_happened":"w","better_play":"b","placement_tip":"p"}],
           "defense_plan":[{"threat":"t","best_answer":"a","placement":"pl","timing":"ti"}],
           "elixir_management":"e","top_tips":["x","y"],"confidence_notes":"c"}
        """.trimIndent()
        val r = Report.parse(json)
        assertEquals("loss", r.resultGuess)
        assertEquals(2, r.opponentDeckSeen.size)
        assertEquals(3, r.keyMoments[0].frameIndex)
        assertEquals(42.5, r.keyMoments[0].timeSec, 1e-9)
        assertEquals("pl", r.defensePlan[0].placement)
        assertEquals(listOf("x", "y"), r.topTips)
    }

    @Test fun schema_requiresEveryProperty() {
        @Suppress("UNCHECKED_CAST")
        val props = (Report.SCHEMA["properties"] as Map<String, Any>).keys
        assertEquals(props.toList(), Report.SCHEMA["required"])
        assertEquals(false, Report.SCHEMA["additionalProperties"])
    }
}
