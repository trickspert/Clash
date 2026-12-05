package com.sandbox.crhelper.decision

/**
 * Elixir regeneration model of the simulator. SANDBOX VALUES, verify against the game version
 * you model: 1 elixir / 2.8 s; ×2 in the last 60 s of regulation and in overtime; ×3 in the
 * last 60 s of overtime.
 */
object ElixirModel {
    const val BASE_PER_SEC = 1f / 2.8f
    const val MAX = 10f
    const val START = 5f

    fun multiplier(timeLeftSec: Int?, overtime: Boolean): Float = when {
        overtime && timeLeftSec != null && timeLeftSec <= 60 -> 3f
        overtime -> 2f
        timeLeftSec != null && timeLeftSec <= 60 -> 2f
        else -> 1f
    }

    fun ratePerSec(timeLeftSec: Int?, overtime: Boolean) = BASE_PER_SEC * multiplier(timeLeftSec, overtime)

    /** Seconds until [have] reaches [need]. */
    fun waitFor(need: Float, have: Float, ratePerSec: Float): Float =
        if (have >= need) 0f else (need - have) / ratePerSec

    /** Expected elixir advantage of answering a [threatCost] push with a [counterCost] card. */
    fun expectedTrade(threatCost: Float, counterCost: Float, effectiveness: Float): Float =
        effectiveness * threatCost - counterCost
}

/** Estimates the opponent's elixir from regeneration and the deployments we saw. */
class EnemyElixirEstimator {
    var value = ElixirModel.START; private set
    private var lastTs = -1L

    fun reset() { value = ElixirModel.START; lastTs = -1L }

    fun tick(tsMs: Long, ratePerSec: Float) {
        if (lastTs >= 0) value = (value + ratePerSec * (tsMs - lastTs).coerceIn(0, 2000) / 1000f).coerceAtMost(ElixirModel.MAX)
        lastTs = tsMs
    }

    fun spend(cost: Int) { value = (value - cost).coerceAtLeast(0f) }
}

/** Running elixir spent by both sides: positive balance = opponent spent more. */
class TradeLedger {
    var ownSpent = 0f; private set
    var enemySpent = 0f; private set
    private var lastElixir: Float? = null
    private var lastTs = -1L

    val balance get() = enemySpent - ownSpent

    fun reset() { ownSpent = 0f; enemySpent = 0f; lastElixir = null; lastTs = -1L }

    fun onEnemyDeploy(cost: Int) { enemySpent += cost }

    /** Detects own spending from the elixir reading: a drop larger than noise after regen. */
    fun onOwnElixir(elixir: Float?, tsMs: Long, ratePerSec: Float) {
        if (elixir == null) return
        val prev = lastElixir
        if (prev != null && lastTs >= 0) {
            val expected = (prev + ratePerSec * (tsMs - lastTs) / 1000f).coerceAtMost(ElixirModel.MAX)
            val drop = expected - elixir
            if (drop >= 0.9f) ownSpent += kotlin.math.round(drop)
        }
        lastElixir = elixir
        lastTs = tsMs
    }
}
