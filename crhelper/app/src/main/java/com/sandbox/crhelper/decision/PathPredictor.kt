package com.sandbox.crhelper.decision

import com.sandbox.crhelper.deck.CardInfo
import com.sandbox.crhelper.deck.CardType
import com.sandbox.crhelper.deck.Grid
import com.sandbox.crhelper.vision.Towers
import kotlin.math.hypot

data class TilePoint(val x: Float, val y: Float)

data class PathPrediction(
    val points: List<TilePoint>,   // one per step, starting at the current position
    val stepS: Float,
    val target: TilePoint,
    /** Seconds until the unit reaches its target (may exceed the horizon). */
    val etaS: Float,
) {
    fun at(tS: Float): TilePoint {
        if (points.isEmpty()) return target
        val i = (tS / stepS).toInt().coerceIn(0, points.size - 1)
        return points[i]
    }

    /** Seconds until the path first reaches y ≤ [y], or null if it doesn't within the horizon. */
    fun timeToY(y: Float): Float? {
        points.forEachIndexed { i, p -> if (p.y <= y) return i * stepS }
        return null
    }
}

/**
 * Predicts where an enemy unit walks: Kalman velocity for speed (and direction for flyers),
 * a lane model for direction on the ground (cross at the bridge, then go for the tower).
 */
object PathPredictor {
    private val ownLeftAggro = TilePoint(Grid.LEFT_LANE_X.toFloat(), 8.5f)
    private val ownRightAggro = TilePoint(Grid.RIGHT_LANE_X.toFloat(), 8.5f)
    private val ownKingAggro = TilePoint(Grid.CENTER_X.toFloat(), 5f)

    fun targetFor(x: Float, towers: Towers): TilePoint {
        val leftAlive = towers.ownLeft != 0
        val rightAlive = towers.ownRight != 0
        return if (x < Grid.CENTER_X) {
            if (leftAlive) ownLeftAggro else ownKingAggro
        } else {
            if (rightAlive) ownRightAggro else ownKingAggro
        }
    }

    fun predict(
        x: Float, y: Float, vx: Float, vy: Float,
        card: CardInfo?, towers: Towers,
        horizonS: Float = 4f, stepS: Float = 0.25f,
    ): PathPrediction {
        val target = targetFor(x, towers)
        if (card?.type == CardType.BUILDING) {
            return PathPrediction(listOf(TilePoint(x, y)), stepS, TilePoint(x, y), 0f)
        }
        val kfSpeed = hypot(vx, vy)
        val speed = when {
            kfSpeed > 0.3f -> kfSpeed.coerceAtMost(Tracker.MAX_SPEED)
            card != null && card.speed > 0f -> card.speed
            else -> 1f
        }
        val flying = card?.flying == true
        val bridge = TilePoint(Grid.laneX(Grid.laneOf(x)).toFloat(), Grid.RIVER_MIN_Y + 0.5f)

        val pts = ArrayList<TilePoint>()
        var px = x; var py = y
        pts += TilePoint(px, py)
        var eta = -1f
        val steps = (horizonS / stepS).toInt()
        for (i in 1..steps) {
            val goal = if (!flying && py > Grid.RIVER_MAX_Y + 0.5f) bridge else target
            var dx = goal.x - px
            var dy = goal.y - py
            val d = hypot(dx, dy)
            if (d < 1e-3f) break
            dx /= d; dy /= d
            if (flying && kfSpeed > 0.3f) {
                // Trust observed heading half-way for flyers (they don't follow lanes).
                dx = 0.5f * dx + 0.5f * vx / kfSpeed
                dy = 0.5f * dy + 0.5f * vy / kfSpeed
                val n = hypot(dx, dy).coerceAtLeast(1e-3f)
                dx /= n; dy /= n
            }
            val stepLen = minOf(speed * stepS, d)
            px += dx * stepLen; py += dy * stepLen
            pts += TilePoint(px, py)
            if (eta < 0 && hypot(target.x - px, target.y - py) <= 1f) eta = i * stepS
        }
        if (eta < 0) {
            val last = pts.last()
            val remaining = if (!flying && last.y > Grid.RIVER_MAX_Y + 0.5f)
                hypot(bridge.x - last.x, bridge.y - last.y) + hypot(target.x - bridge.x, target.y - bridge.y)
            else hypot(target.x - last.x, target.y - last.y)
            eta = (pts.size - 1) * stepS + remaining / speed
        }
        return PathPrediction(pts, stepS, target, eta)
    }
}
