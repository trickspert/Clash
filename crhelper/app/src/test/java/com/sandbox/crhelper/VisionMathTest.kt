package com.sandbox.crhelper

import com.sandbox.crhelper.deck.DeckParser
import com.sandbox.crhelper.deck.Grid
import com.sandbox.crhelper.decision.Kalman2D
import com.sandbox.crhelper.decision.PathPredictor
import com.sandbox.crhelper.vision.ArenaGeometry
import com.sandbox.crhelper.vision.Letterbox
import com.sandbox.crhelper.vision.MatchClock
import com.sandbox.crhelper.vision.RawBox
import com.sandbox.crhelper.vision.ScreenLayout
import com.sandbox.crhelper.vision.Team
import com.sandbox.crhelper.vision.TextParsers
import com.sandbox.crhelper.vision.Towers
import com.sandbox.crhelper.vision.YoloDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionMathTest {

    @Test
    fun decksJsonParsesWithThreeDecks() {
        val db = DeckParser.parse(TestAssets.text("decks.json"))
        assertEquals(listOf("hog_2_6", "golem_beatdown", "log_bait"), db.decks.map { it.id })
        db.decks.forEach { d ->
            assertEquals(8, d.cards.size)
            assertEquals(Grid.W, d.heatmap.size)
            assertEquals(Grid.H, d.heatmap[0].size)
            assertEquals(0f, d.heat(9, 16)) // river
        }
    }

    @Test
    fun hogDeckAverageIs2point6() {
        val db = DeckParser.parse(TestAssets.text("decks.json"))
        val avg = db.deck("hog_2_6")!!.cards.sumOf { db.cost(it) } / 8.0
        assertEquals(2.625, avg, 1e-9)
    }

    @Test
    fun layoutParses() {
        val l = ScreenLayout.parse(TestAssets.text("layout.json"))
        assertEquals(4, l.handSlots.size)
        assertEquals(6, l.towerLabels.size)
    }

    @Test
    fun geometryRoundTrips() {
        val g = ArenaGeometry(com.sandbox.crhelper.vision.RectN(0.02f, 0.10f, 0.98f, 0.80f))
        for (x in 1..17) for (y in listOf(1, 16, 32)) {
            val (nx, ny) = g.toNorm(x.toFloat(), y.toFloat())
            val (tx, ty) = g.toTile(nx, ny)
            assertEquals(x.toFloat(), tx, 1e-4f)
            assertEquals(y.toFloat(), ty, 1e-4f)
        }
        // y = 1 is at the bottom of the arena on screen.
        assertTrue(g.toNorm(9f, 1f).second > g.toNorm(9f, 32f).second)
    }

    @Test
    fun kalmanLearnsVelocity() {
        val kf = Kalman2D(14f, 26f)
        for (i in 1..30) {
            kf.predict(1f / 15)
            kf.update(14f, 26f - 2f * i / 15)
        }
        assertEquals(-2f, kf.vy, 0.15f)
        assertEquals(0f, kf.vx, 0.15f)
    }

    @Test
    fun groundPathCrossesAtBridge() {
        val p = PathPredictor.predict(12f, 28f, 0f, -1f, null, Towers(), horizonS = 12f)
        val crossing = p.points.first { it.y < 17f }
        assertEquals(14f, crossing.x, 0.8f)
        assertTrue(p.etaS > 5f)
    }

    @Test
    fun yoloDecodeChannelsFirstNormalised() {
        // 2 classes, 3 anchors, layout [1, 6, 3].
        val n = 3
        val out = FloatArray(6 * n)
        fun set(c: Int, i: Int, v: Float) { out[c * n + i] = v }
        // anchor 0: class 1, 0.9 at (0.5, 0.5, 0.1, 0.1)
        set(0, 0, .5f); set(1, 0, .5f); set(2, 0, .1f); set(3, 0, .1f); set(5, 0, .9f)
        // anchor 1: same box slightly shifted, lower score → suppressed
        set(0, 1, .51f); set(1, 1, .5f); set(2, 1, .1f); set(3, 1, .1f); set(5, 1, .6f)
        // anchor 2: below threshold
        set(4, 2, .1f)
        val boxes = YoloDecoder.decode(out, intArrayOf(1, 6, n), 2, 640, 0.25f)
        assertEquals(2, boxes.size)
        assertEquals(320f, boxes[0].cx, 1e-3f)
        val kept = YoloDecoder.nms(boxes, 0.5f)
        assertEquals(1, kept.size)
        assertEquals(1, kept[0].cls)
    }

    @Test
    fun letterboxUnmaps() {
        val lb = Letterbox.fit(400, 800, 640)
        assertEquals(0.8f, lb.scale, 1e-6f)
        assertEquals(160f, lb.padX, 1e-4f)
        assertEquals(200f, lb.unmapX(320f), 1e-3f)
        assertEquals(400f, lb.unmapY(320f), 1e-3f)
    }

    @Test
    fun labelsAndTeamColour() {
        assertEquals("hog_rider" to Team.ENEMY, YoloDecoder.splitLabel("hog_rider_enemy"))
        assertEquals("knight" to null, YoloDecoder.splitLabel("knight"))
        assertEquals(Team.ENEMY, YoloDecoder.teamFromBarColor(20, 2))
        assertEquals(Team.ALLY, YoloDecoder.teamFromBarColor(1, 15))
        assertNull(YoloDecoder.teamFromBarColor(8, 7))
        val box = RawBox(10f, 10f, 4f, 4f, 0, 1f)
        assertEquals(1f, YoloDecoder.iou(box, box), 1e-6f)
    }

    @Test
    fun textParsing() {
        assertEquals(167, TextParsers.parseClock("2:47"))
        assertEquals(59, TextParsers.parseClock("0.59"))
        assertNull(TextParsers.parseClock("Overtime"))
        assertEquals(1432, TextParsers.parseInt("1 432", 0..9999))
        assertEquals(10, TextParsers.parseInt("lO", 0..10))
        assertNull(TextParsers.parseInt("12", 0..10))

        val bar = BooleanArray(100) { it < 47 }
        assertEquals(4.7f, TextParsers.elixirFromBar(bar)!!, 0.01f)
        assertEquals(4.7f, TextParsers.fuseElixir(4.7f, 4)!!, 1e-6f)
        assertEquals(5f, TextParsers.fuseElixir(4.7f, 5)!!, 1e-6f)  // digit wins over a noisy bar
        assertEquals(6f, TextParsers.fuseElixir(null, 6)!!, 1e-6f)
    }

    @Test
    fun clockDetectsOvertime() {
        val c = MatchClock()
        assertTrue(!c.update(3, false))
        assertTrue(c.update(119, false))
    }
}
