package com.sandbox.crhelper.vision

/** Pure parsing of OCR text and pixel masks. */
object TextParsers {

    private val clock = Regex("""(\d{1,2})\s*[:.]\s*(\d{2})""")
    private val digits = Regex("""\d+""")

    /** "2:47" → 167. OCR often reads ':' as '.', both are accepted. */
    fun parseClock(text: String): Int? {
        val m = clock.find(text) ?: return null
        val min = m.groupValues[1].toInt()
        val sec = m.groupValues[2].toInt()
        if (sec >= 60 || min > 5) return null
        return min * 60 + sec
    }

    /** First integer in the text, with common OCR letter/digit confusions fixed. */
    fun parseInt(text: String, range: IntRange): Int? {
        val fixed = text.replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1')
            .replace('S', '5').replace('B', '8').replace(" ", "")
        val v = digits.find(fixed)?.value?.toIntOrNull() ?: return null
        return v.takeIf { it in range }
    }

    /**
     * Elixir bar → elixir. [columnFilled] holds, for each pixel column of the bar ROI, whether
     * that column is mostly elixir-coloured. The bar fills left to right, so the fill is the
     * rightmost filled column, ignoring isolated noise.
     */
    fun elixirFromBar(columnFilled: BooleanArray): Float? {
        if (columnFilled.size < 10) return null
        var run = 0
        var last = -1
        for (i in columnFilled.indices) {
            if (columnFilled[i]) { run++; if (run >= 2) last = i } else run = 0
        }
        val frac = (last + 1).toFloat() / columnFilled.size
        return (frac * 10f).coerceIn(0f, 10f)
    }

    /**
     * Combines the bar estimate (continuous, noisy) with the OCR digit (integer = floor of elixir).
     * Either may be missing.
     */
    fun fuseElixir(bar: Float?, digit: Int?): Float? = when {
        digit != null && digit in 0..10 && bar != null -> {
            val lo = digit.toFloat()
            val hi = if (digit == 10) 10f else digit + 0.99f
            bar.coerceIn(lo, hi)
        }
        digit != null && digit in 0..10 -> digit.toFloat()
        bar != null -> bar
        else -> null
    }
}

/**
 * Tracks the match clock across frames. The clock counts down; when it jumps back up after
 * reaching (near) zero the match went to overtime.
 */
class MatchClock {
    var overtime = false
        private set
    private var last: Int? = null

    fun update(timeLeft: Int?, ocrSaysOvertime: Boolean): Boolean {
        if (ocrSaysOvertime) overtime = true
        val prev = last
        if (timeLeft != null) {
            if (prev != null && prev <= 5 && timeLeft >= 60) overtime = true
            last = timeLeft
        }
        return overtime
    }

    fun reset() { overtime = false; last = null }
}
