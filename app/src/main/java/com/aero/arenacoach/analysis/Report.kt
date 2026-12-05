package com.aero.arenacoach.analysis

import org.json.JSONArray
import org.json.JSONObject

/** Coaching report returned by the model (structured output). Parsed with org.json (Android built-in). */
data class Report(
    val summary: String,
    val resultGuess: String,
    val playerDeckSeen: List<String>,
    val opponentDeckSeen: List<String>,
    val keyMoments: List<KeyMoment>,
    val defensePlan: List<DefenseItem>,
    val elixirManagement: String,
    val topTips: List<String>,
    val confidenceNotes: String,
) {
    data class KeyMoment(
        val frameIndex: Int,
        val timeSec: Double,
        val severity: String,
        val whatHappened: String,
        val betterPlay: String,
        val placementTip: String,
    )

    data class DefenseItem(
        val threat: String,
        val bestAnswer: String,
        val placement: String,
        val timing: String,
    )

    companion object {
        /** JSON schema sent as output_config.format. Must stay in sync with [parse]. */
        val SCHEMA: Map<String, Any> = run {
            fun str() = mapOf("type" to "string")
            fun strArr() = mapOf("type" to "array", "items" to str())
            fun obj(props: Map<String, Any>) = mapOf(
                "type" to "object",
                "additionalProperties" to false,
                "required" to props.keys.toList(),
                "properties" to props,
            )
            obj(
                linkedMapOf(
                    "summary" to str(),
                    "result_guess" to mapOf("type" to "string", "enum" to listOf("win", "loss", "draw", "unknown")),
                    "player_deck_seen" to strArr(),
                    "opponent_deck_seen" to strArr(),
                    "key_moments" to mapOf(
                        "type" to "array",
                        "items" to obj(
                            linkedMapOf(
                                "frame_index" to mapOf("type" to "integer"),
                                "time_sec" to mapOf("type" to "number"),
                                "severity" to mapOf("type" to "string", "enum" to listOf("minor", "major", "critical")),
                                "what_happened" to str(),
                                "better_play" to str(),
                                "placement_tip" to str(),
                            )
                        ),
                    ),
                    "defense_plan" to mapOf(
                        "type" to "array",
                        "items" to obj(
                            linkedMapOf(
                                "threat" to str(),
                                "best_answer" to str(),
                                "placement" to str(),
                                "timing" to str(),
                            )
                        ),
                    ),
                    "elixir_management" to str(),
                    "top_tips" to strArr(),
                    "confidence_notes" to str(),
                )
            )
        }

        fun parse(json: String): Report {
            val o = JSONObject(json)
            fun JSONArray?.strings(): List<String> =
                if (this == null) emptyList() else (0 until length()).map { getString(it) }
            val moments = o.optJSONArray("key_moments")?.let { a ->
                (0 until a.length()).map { i ->
                    val m = a.getJSONObject(i)
                    KeyMoment(
                        frameIndex = m.optInt("frame_index", -1),
                        timeSec = m.optDouble("time_sec", 0.0),
                        severity = m.optString("severity", "minor"),
                        whatHappened = m.optString("what_happened"),
                        betterPlay = m.optString("better_play"),
                        placementTip = m.optString("placement_tip"),
                    )
                }
            } ?: emptyList()
            val defense = o.optJSONArray("defense_plan")?.let { a ->
                (0 until a.length()).map { i ->
                    val d = a.getJSONObject(i)
                    DefenseItem(
                        threat = d.optString("threat"),
                        bestAnswer = d.optString("best_answer"),
                        placement = d.optString("placement"),
                        timing = d.optString("timing"),
                    )
                }
            } ?: emptyList()
            return Report(
                summary = o.optString("summary"),
                resultGuess = o.optString("result_guess", "unknown"),
                playerDeckSeen = o.optJSONArray("player_deck_seen").strings(),
                opponentDeckSeen = o.optJSONArray("opponent_deck_seen").strings(),
                keyMoments = moments,
                defensePlan = defense,
                elixirManagement = o.optString("elixir_management"),
                topTips = o.optJSONArray("top_tips").strings(),
                confidenceNotes = o.optString("confidence_notes"),
            )
        }
    }
}
