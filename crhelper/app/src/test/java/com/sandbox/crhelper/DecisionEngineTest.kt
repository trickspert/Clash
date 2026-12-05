package com.sandbox.crhelper

import com.sandbox.crhelper.capture.SyntheticStateInjector
import com.sandbox.crhelper.deck.Action
import com.sandbox.crhelper.deck.DeckDb
import com.sandbox.crhelper.deck.DeckParser
import com.sandbox.crhelper.deck.Mode
import com.sandbox.crhelper.decision.DecisionEngine
import com.sandbox.crhelper.decision.ModeFsm
import com.sandbox.crhelper.vision.Detection
import com.sandbox.crhelper.vision.FrameState
import com.sandbox.crhelper.vision.Team
import com.sandbox.crhelper.vision.Towers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DecisionEngineTest {

    companion object {
        val db: DeckDb by lazy { DeckParser.parse(TestAssets.text("decks.json")) }
    }

    private fun frame(
        ts: Long, elixir: Float?, hand: List<String?>, dets: List<Detection> = emptyList(),
        timeLeft: Int? = 150, overtime: Boolean = false, towers: Towers = Towers(1500, 2500, 1500, 1500, 2500, 1500),
    ) = FrameState(ts, elixir, hand, null, towers, timeLeft, overtime, dets, "test")

    /** Feeds a unit walking along a straight line for [frames] frames at 15 FPS. */
    private fun walk(
        engine: DecisionEngine, deckId: String, label: String, x: Float, y0: Float, vy: Float,
        elixir: Float, hand: List<String?>, frames: Int = 20,
    ) = (0 until frames).map { i ->
        val ts = i * 66L
        val y = y0 + vy * ts / 1000f
        engine.recommend(frame(ts, elixir, hand, listOf(Detection(label, Team.ENEMY, x, y, 0.9f))), db.deck(deckId)!!)
    }.last()

    @Test
    fun hogRiderIsPulledByCannonInTheCentre() {
        val engine = DecisionEngine(db)
        val hand = listOf("cannon", "musketeer", "ice_spirit", "fireball")
        val p = walk(engine, "hog_2_6", "hog_rider", 14f, 26f, -2f, elixir = 6f, hand = hand, frames = 30)
        assertEquals(Mode.DEFEND, p.mode)
        assertEquals(Action.DEFEND, p.action)
        assertEquals("cannon", p.card)
        assertTrue("pull tile should be central, was ${p.tileX}", p.tileX in 8..11)
        assertTrue("pull tile on own half, was ${p.tileY}", p.tileY in 9..13)
        assertTrue(p.reason, p.reason.contains("Cannon"))
        assertTrue(p.threatPath.isNotEmpty())
        assertTrue("trade should be positive: ${p.expectedTrade}", (p.expectedTrade ?: -1f) > 0f)
    }

    @Test
    fun goblinBarrelOnTowerIsLogged() {
        val engine = DecisionEngine(db)
        val hand = listOf("the_log", "musketeer", "hog_rider", "cannon")
        var p = engine.recommend(frame(0, 5f, hand), db.deck("hog_2_6")!!)
        repeat(4) { i ->
            val dets = (0 until 3).map { k -> Detection("goblin_barrel", Team.ENEMY, 3.5f + k * 0.6f, 9f, 0.9f) }
            p = engine.recommend(frame(100L + i * 66, 5f, hand, dets), db.deck("hog_2_6")!!)
        }
        assertEquals("the_log", p.card)
        assertTrue("log should land on the goblins (y≈9), was ${p.tileY}", p.tileY in 7..11)
    }

    @Test
    fun calmStateWithElixirPushesWinCondition() {
        val engine = DecisionEngine(db)
        val hand = listOf("hog_rider", "skeletons", "ice_golem", "the_log")
        var p = engine.recommend(frame(0, 8f, hand), db.deck("hog_2_6")!!)
        p = engine.recommend(frame(66, 8f, hand), db.deck("hog_2_6")!!)
        assertEquals(Mode.SPELL_CYCLE, p.mode)
        assertEquals(Action.PUSH, p.action)
        assertEquals("hog_rider", p.card)
        assertTrue("bridge tile, was ${p.tileX},${p.tileY}", p.tileY in 13..15 && (p.tileX in 2..6 || p.tileX in 12..16))
    }

    @Test
    fun golemWaitsUntilFullElixir() {
        val engine = DecisionEngine(db)
        val deck = db.deck("golem_beatdown")!!
        val hand = listOf("golem", "night_witch", "tornado", "mega_minion")
        val wait = engine.recommend(frame(0, 5f, hand), deck)
        assertEquals(Action.WAIT, wait.action)
        val push = engine.recommend(frame(66, 10f, hand), deck)
        assertEquals(Action.PUSH, push.action)
        assertEquals("golem", push.card)
        assertTrue("golem goes in the back, y=${push.tileY}", push.tileY <= 3)
    }

    @Test
    fun overtimeIsAbsorbing() {
        val fsm = ModeFsm()
        assertEquals(Mode.OVERTIME, fsm.step(0, overtime = true, threatActive = false, allyPushValue = 0f))
        assertEquals(Mode.OVERTIME, fsm.step(5000, overtime = false, threatActive = true, allyPushValue = 0f))
    }

    @Test
    fun fsmGoesDefendCounterpushThenSpellCycle() {
        val fsm = ModeFsm(dwellMs = 500, counterpushHoldMs = 3000)
        assertEquals(Mode.DEFEND, fsm.step(0, false, threatActive = true, allyPushValue = 0f))
        assertEquals(Mode.DEFEND, fsm.step(100, false, threatActive = false, allyPushValue = 4f)) // dwell
        assertEquals(Mode.COUNTERPUSH, fsm.step(700, false, threatActive = false, allyPushValue = 4f))
        assertEquals(Mode.COUNTERPUSH, fsm.step(1000, false, threatActive = false, allyPushValue = 0f))
        assertEquals(Mode.SPELL_CYCLE, fsm.step(1600, false, threatActive = false, allyPushValue = 0f))
    }

    @Test
    fun unknownHandLowersConfidenceButStillAnswers() {
        val engine = DecisionEngine(db)
        val p = walk(engine, "log_bait", "giant", 4f, 19f, -0.75f, elixir = 7f, hand = listOf(null, null, null, null), frames = 30)
        assertEquals("inferno_tower", p.card)
        assertTrue("confidence ${p.confidence}", p.confidence < 0.7f)
    }

    @Test
    fun fullSyntheticMatchStaysUnderLatencyBudget() {
        for (deckId in listOf("hog_2_6", "golem_beatdown", "log_bait")) {
            val deck = db.deck(deckId)!!
            val engine = DecisionEngine(db)
            val sim = SyntheticStateInjector(db, deck, seed = 11)
            val modes = HashSet<Mode>()
            var maxMs = 0f
            var actions = 0
            // 3 min regulation + 2 min overtime at 15 FPS.
            repeat(300 * 15) {
                val f = sim.step(66)
                val p = engine.recommend(f, deck)
                modes += p.mode
                maxMs = maxOf(maxMs, p.decideMs)
                if (p.action != Action.WAIT && p.card != null) actions++
                sim.apply(p)
            }
            println("[$deckId] modes=$modes maxDecideMs=$maxMs nonWait=$actions snapshot=${engine.lastSnapshot?.let { "enemyElixir=${it.enemyElixir} balance=${it.spendBalance}" }}")
            assertTrue("$deckId visited $modes", Mode.DEFEND in modes && Mode.OVERTIME in modes && Mode.SPELL_CYCLE in modes)
            assertTrue("$deckId decide latency $maxMs ms", maxMs < 200f)
            assertNotNull(engine.lastSnapshot)
        }
    }
}

object TestAssets {
    fun text(name: String): String {
        val candidates = listOf(File("src/main/assets/$name"), File("app/src/main/assets/$name"), File("crhelper/app/src/main/assets/$name"))
        return candidates.first { it.exists() }.readText()
    }
}
