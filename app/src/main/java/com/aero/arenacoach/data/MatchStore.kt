package com.aero.arenacoach.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One recorded match on disk: filesDir/matches/<id>/{video.mp4, meta.json, report.json, frames/}. */
data class Match(
    val id: String,
    val createdAtMs: Long,
    val durationSec: Double,
    val marksSec: List<Double>,
    val deck: String,
    val notes: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("createdAtMs", createdAtMs)
        .put("durationSec", durationSec)
        .put("marksSec", JSONArray(marksSec))
        .put("deck", deck)
        .put("notes", notes)

    companion object {
        fun fromJson(o: JSONObject): Match {
            val marks = o.optJSONArray("marksSec")
            return Match(
                id = o.getString("id"),
                createdAtMs = o.optLong("createdAtMs"),
                durationSec = o.optDouble("durationSec", 0.0),
                marksSec = if (marks == null) emptyList() else (0 until marks.length()).map { marks.getDouble(it) },
                deck = o.optString("deck"),
                notes = o.optString("notes"),
            )
        }
    }
}

class MatchStore(context: Context) {
    private val root = File(context.filesDir, "matches").apply { mkdirs() }

    fun dir(id: String) = File(root, id)
    fun videoFile(id: String) = File(dir(id), "video.mp4")
    fun framesDir(id: String) = File(dir(id), "frames")
    fun frameFile(id: String, index: Int) = File(framesDir(id), "f%03d.jpg".format(index))
    private fun metaFile(id: String) = File(dir(id), "meta.json")
    private fun reportFile(id: String) = File(dir(id), "report.json")

    fun newId(): String = "m" + System.currentTimeMillis()

    fun save(match: Match) {
        dir(match.id).mkdirs()
        val tmp = File(dir(match.id), "meta.json.tmp")
        tmp.writeText(match.toJson().toString(2))
        tmp.renameTo(metaFile(match.id))
    }

    fun load(id: String): Match? = runCatching { Match.fromJson(JSONObject(metaFile(id).readText())) }.getOrNull()

    /** Newest first. Skips folders whose meta or video is missing (e.g. a recording that never started). */
    fun list(): List<Match> = (root.listFiles() ?: emptyArray())
        .filter { it.isDirectory }
        .mapNotNull { d -> load(d.name)?.takeIf { videoFile(it.id).length() > 0 } }
        .sortedByDescending { it.createdAtMs }

    fun saveReport(id: String, json: String) = reportFile(id).writeText(json)
    fun loadReportJson(id: String): String? = reportFile(id).takeIf { it.exists() }?.readText()

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }
}
