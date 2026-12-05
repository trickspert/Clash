package com.sandbox.crhelper.decision

import com.sandbox.crhelper.deck.Mode

/**
 * DEFEND ↔ COUNTERPUSH ↔ SPELL_CYCLE, with OVERTIME as an absorbing state.
 *
 *  - OVERTIME: entered as soon as the clock says overtime; never left during the match.
 *  - DEFEND: entered immediately when a threat is active.
 *  - COUNTERPUSH: after DEFEND, while surviving own troops worth ≥ [counterpushMinValue] push up,
 *    for at most [counterpushHoldMs].
 *  - SPELL_CYCLE: otherwise (build elixir, chip, cycle, start pushes).
 *
 * Leaving DEFEND or switching between the calm states requires the new state to be wanted for
 * [dwellMs] in a row, so the overlay doesn't flicker on detector noise.
 */
class ModeFsm(
    private val dwellMs: Long = 700,
    private val counterpushHoldMs: Long = 8000,
    private val counterpushMinValue: Float = 3f,
) {
    var mode = Mode.SPELL_CYCLE; private set
    private var enteredAt = 0L
    private var pending: Mode? = null
    private var pendingSince = 0L

    fun reset() { mode = Mode.SPELL_CYCLE; enteredAt = 0L; pending = null }

    fun step(tsMs: Long, overtime: Boolean, threatActive: Boolean, allyPushValue: Float): Mode {
        if (mode == Mode.OVERTIME) return mode
        val wanted = when {
            overtime -> Mode.OVERTIME
            threatActive -> Mode.DEFEND
            (mode == Mode.DEFEND || (mode == Mode.COUNTERPUSH && tsMs - enteredAt <= counterpushHoldMs)) &&
                allyPushValue >= counterpushMinValue -> Mode.COUNTERPUSH
            else -> Mode.SPELL_CYCLE
        }
        if (wanted == mode) { pending = null; return mode }
        if (wanted == Mode.OVERTIME || wanted == Mode.DEFEND) { enter(wanted, tsMs); return mode }

        if (pending != wanted) { pending = wanted; pendingSince = tsMs }
        if (tsMs - pendingSince >= dwellMs) enter(wanted, tsMs)
        return mode
    }

    private fun enter(m: Mode, tsMs: Long) { mode = m; enteredAt = tsMs; pending = null }
}
