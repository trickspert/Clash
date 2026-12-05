package com.sandbox.crhelper.vision

enum class Team { ALLY, ENEMY }

/** One detected unit, in arena tile coordinates (continuous; integer = tile centre). */
data class Detection(
    val label: String,
    val team: Team,
    val x: Float,
    val y: Float,
    val confidence: Float,
)

/** Tower hit points read from the screen. null = unread, 0 = destroyed. */
data class Towers(
    val enemyLeft: Int? = null,
    val enemyKing: Int? = null,
    val enemyRight: Int? = null,
    val ownLeft: Int? = null,
    val ownKing: Int? = null,
    val ownRight: Int? = null,
)

data class StageTimings(
    val preprocessMs: Float = 0f,
    val detectMs: Float = 0f,
    val ocrMs: Float = 0f,
    val matchMs: Float = 0f,
    val decideMs: Float = 0f,
) {
    val totalMs get() = preprocessMs + detectMs + ocrMs + matchMs + decideMs
}

/** Everything the decision engine needs from one frame. */
data class FrameState(
    val timestampMs: Long,
    /** 0..10, null if unread. */
    val elixir: Float?,
    /** 4 slots, left→right; null = unknown slot. */
    val hand: List<String?>,
    val nextCard: String?,
    val towers: Towers,
    /** Seconds left on the match clock, null if unread. */
    val timeLeftSec: Int?,
    val overtime: Boolean,
    val detections: List<Detection>,
    val source: String,
    val timings: StageTimings = StageTimings(),
    /** What the vision pipeline could not do on this frame (missing model, OCR failure...). */
    val notes: List<String> = emptyList(),
) {
    val handKnown get() = hand.any { it != null }
}
