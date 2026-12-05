package com.aero.arenacoach.record

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure helpers for recording and frame sampling. No Android types, so they are unit-tested on the JVM. */
object RecordMath {

    data class Size(val width: Int, val height: Int)

    /**
     * Scales a screen size so its short side is at most [maxShortSide], keeping the aspect ratio,
     * and rounds both sides down to a multiple of 16 (H.264 encoders on many phones reject other sizes).
     */
    fun fitRecordSize(screenW: Int, screenH: Int, maxShortSide: Int = 720): Size {
        require(screenW > 0 && screenH > 0) { "screen size must be positive" }
        val shortSide = min(screenW, screenH)
        val scale = if (shortSide > maxShortSide) maxShortSide.toDouble() / shortSide else 1.0
        fun align(v: Int) = max(16, (v / 16) * 16)
        return Size(align((screenW * scale).roundToInt()), align((screenH * scale).roundToInt()))
    }

    /** One planned frame: when to grab it, and whether the player marked a moment there. */
    data class SamplePoint(val timeSec: Double, val nearMark: Boolean)

    /**
     * Plans which timestamps to extract from a recording.
     *
     * Every player mark gets frames shortly before, at, and after the mark (the lead-up usually matters
     * more than the moment itself). The remaining budget is spread evenly across the match.
     * Points closer than [minSpacingSec] to an already chosen point are dropped. Mark frames win ties.
     */
    fun planSamples(
        durationSec: Double,
        marksSec: List<Double>,
        maxFrames: Int = 30,
        minSpacingSec: Double = 1.0,
        markOffsets: List<Double> = listOf(-4.0, -1.5, 1.5),
    ): List<SamplePoint> {
        if (durationSec <= 0.0 || maxFrames <= 0) return emptyList()
        val lastT = max(0.0, durationSec - 0.25)
        fun clamp(t: Double) = t.coerceIn(0.0, lastT)

        val chosen = ArrayList<SamplePoint>()
        fun tryAdd(t: Double, nearMark: Boolean): Boolean {
            if (chosen.size >= maxFrames) return false
            val c = clamp(t)
            if (chosen.any { kotlin.math.abs(it.timeSec - c) < minSpacingSec }) return false
            chosen += SamplePoint(c, nearMark)
            return true
        }

        // Marks first, most recent last; cap mark frames at 60% of the budget so the overview survives.
        val markBudget = (maxFrames * 0.6).toInt()
        var markFrames = 0
        for (m in marksSec.filter { it in 0.0..durationSec }.sorted()) {
            for (off in markOffsets) {
                if (markFrames >= markBudget) break
                if (tryAdd(m + off, true)) markFrames++
            }
        }

        // Evenly spaced overview frames for the rest.
        val remaining = maxFrames - chosen.size
        if (remaining > 0) {
            val step = durationSec / (remaining + 1)
            for (i in 1..remaining) tryAdd(step * i, false)
        }
        return chosen.sortedBy { it.timeSec }
    }

    fun formatClock(sec: Double): String {
        val s = max(0, sec.roundToInt())
        return "%d:%02d".format(s / 60, s % 60)
    }
}
