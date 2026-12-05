package com.sandbox.crhelper.capture

import com.sandbox.crhelper.deck.Action
import com.sandbox.crhelper.deck.CardType
import com.sandbox.crhelper.deck.Deck
import com.sandbox.crhelper.deck.DeckDb
import com.sandbox.crhelper.deck.Grid
import com.sandbox.crhelper.decision.ElixirModel
import com.sandbox.crhelper.decision.PathPredictor
import com.sandbox.crhelper.decision.Placement
import com.sandbox.crhelper.vision.Detection
import com.sandbox.crhelper.vision.FrameState
import com.sandbox.crhelper.vision.Team
import com.sandbox.crhelper.vision.Towers
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Simulated match that produces [FrameState]s without the game, the screen or a vision model.
 * Use it to exercise the decision engine and the overlay end to end.
 *
 * The opponent plays scripted pushes; with [autoPlay] the simulator plays the engine's
 * recommendations for you, so defenses resolve and counterpushes happen. Pure Kotlin.
 */
class SyntheticStateInjector(
    private val db: DeckDb,
    private val deck: Deck,
    seed: Int = 7,
    var autoPlay: Boolean = true,
) {
    private class Unit(val label: String, val team: Team, var x: Float, var y: Float, var lifeMs: Long, var doomedAtMs: Long = -1)

    private val rnd = Random(seed)
    private var tMs = 0L
    private var timeLeft = 180f
    private var overtime = false
    private var elixir = ElixirModel.START
    private val cycle = ArrayDeque(deck.cards.shuffled(rnd))
    private val units = ArrayList<Unit>()
    private var nextPushMs = 3000L
    private var towers = Towers(1500, 2500, 1500, 1500, 2500, 1500)
    private var lastPlayedMs = -10_000L

    private val enemyPushes = listOf(
        listOf("hog_rider"),
        listOf("balloon"),
        listOf("goblin_gang"),
        listOf("minions"),
        listOf("golem", "night_witch"),
        listOf("skeleton_army"),
        listOf("giant", "musketeer"),
        listOf("goblin_barrel"),
        listOf("wizard"),
    )

    val hand: List<String> get() = cycle.take(4)

    /** Advances the simulation by [dtMs] and returns the frame the vision pipeline would see. */
    fun step(dtMs: Long): FrameState {
        tMs += dtMs
        val dt = dtMs / 1000f
        if (!overtime) {
            timeLeft -= dt
            if (timeLeft <= 0f) { overtime = true; timeLeft = 120f }
        } else timeLeft = (timeLeft - dt).coerceAtLeast(0f)
        elixir = (elixir + ElixirModel.ratePerSec(timeLeft.toInt(), overtime) * dt).coerceAtMost(ElixirModel.MAX)

        if (tMs >= nextPushMs) {
            spawnEnemyPush()
            nextPushMs = tMs + (7000L..12000L).random(rnd)
        }
        moveUnits(dt)

        val dets = units.map { u ->
            Detection(u.label, u.team, u.x + rnd.nextFloat() * 0.3f - 0.15f, u.y + rnd.nextFloat() * 0.3f - 0.15f, 0.8f + rnd.nextFloat() * 0.15f)
        }
        return FrameState(
            timestampMs = tMs,
            elixir = (kotlin.math.floor(elixir * 10f) / 10f),
            hand = hand,
            nextCard = cycle.elementAtOrNull(4),
            towers = towers,
            timeLeftSec = timeLeft.toInt(),
            overtime = overtime,
            detections = dets,
            source = "synthetic",
        )
    }

    /** Plays a recommendation if autoPlay is on, it is due now, affordable and in hand. */
    fun apply(p: Placement) {
        if (!autoPlay || p.action == Action.WAIT || p.card == null || p.placeInMs > 0) return
        if (tMs - lastPlayedMs < 1500) return
        val card = db.card(p.card) ?: return
        if (p.card !in hand || elixir < card.elixir) return
        elixir -= card.elixir
        cycle.remove(p.card); cycle.addLast(p.card)
        lastPlayedMs = tMs
        val tx = p.tileX.toFloat(); val ty = p.tileY.toFloat()
        if (card.type == CardType.SPELL && !card.deployAnywhere) {
            val doom = tMs + (card.spellDelayS * 1000).toLong()
            units.filter { it.team == Team.ENEMY && hypot(it.x - tx, it.y - ty) <= card.spellRadius + 0.5f }
                .forEach { it.doomedAtMs = doom }
            if (ty >= 24f) damageEnemyTower(tx, 300)
        } else {
            val label = if (card.id == "goblin_barrel") "goblin_barrel" else card.id
            units += Unit(label, Team.ALLY, tx, ty, lifeMs = 9000)
        }
    }

    private fun spawnEnemyPush() {
        val push = enemyPushes.random(rnd)
        val right = rnd.nextBoolean()
        val x = (if (right) Grid.RIGHT_LANE_X else Grid.LEFT_LANE_X).toFloat()
        push.forEachIndexed { i, label ->
            val c = db.card(label)
            val y = when {
                label == "goblin_barrel" -> 8.5f          // lands on our tower
                c?.tank == true -> 30f
                else -> 27f + i
            }
            val count = if (c?.swarm == true) 3 else 1
            repeat(count) { k -> units += Unit(label, Team.ENEMY, x + k * 0.8f - (count - 1) * 0.4f, y, lifeMs = 25_000) }
        }
    }

    private fun moveUnits(dt: Float) {
        val dtMs = (dt * 1000).toLong()
        for (u in units) {
            u.lifeMs -= dtMs
            val c = db.card(u.label)
            val speed = c?.speed?.takeIf { it > 0f } ?: 1f
            if (u.team == Team.ENEMY) {
                val p = PathPredictor.predict(u.x, u.y, 0f, 0f, c, towers, horizonS = dt + 0.01f, stepS = dt.coerceAtLeast(0.01f))
                p.points.getOrNull(1)?.let { u.x = it.x; u.y = it.y }
                if (hypot(u.x - p.target.x, u.y - p.target.y) <= 1.2f) damageOwnTower(u.x, ((c?.threat ?: 3) * 30 * dt).toInt())
                // Defenders nearby kill the unit after a short fight.
                if (u.doomedAtMs < 0 && units.any { it.team == Team.ALLY && hypot(it.x - u.x, it.y - u.y) <= 2.5f }) {
                    u.doomedAtMs = tMs + 1500
                }
            } else {
                // Own troops walk up their lane toward the enemy princess tower.
                val tx = Grid.laneX(Grid.laneOf(u.x)).toFloat()
                val ty = 25f
                val d = hypot(tx - u.x, ty - u.y)
                if (d > 1f) { u.x += (tx - u.x) / d * speed * dt; u.y += (ty - u.y) / d * speed * dt }
                else damageEnemyTower(u.x, ((c?.threat ?: 3) * 30 * dt).toInt())
            }
        }
        units.removeAll { it.lifeMs <= 0 || (it.doomedAtMs in 0..tMs) }
    }

    private fun damageOwnTower(x: Float, dmg: Int) {
        towers = if (x < Grid.CENTER_X) towers.copy(ownLeft = ((towers.ownLeft ?: 0) - dmg).coerceAtLeast(0))
        else towers.copy(ownRight = ((towers.ownRight ?: 0) - dmg).coerceAtLeast(0))
    }

    private fun damageEnemyTower(x: Float, dmg: Int) {
        towers = if (x < Grid.CENTER_X) towers.copy(enemyLeft = ((towers.enemyLeft ?: 0) - dmg).coerceAtLeast(0))
        else towers.copy(enemyRight = ((towers.enemyRight ?: 0) - dmg).coerceAtLeast(0))
    }
}
