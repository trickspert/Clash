package com.sandbox.crhelper.decision

import com.sandbox.crhelper.vision.Detection
import com.sandbox.crhelper.vision.Team
import kotlin.math.hypot

class Track(
    val id: Int,
    val label: String,
    val team: Team,
    x: Float,
    y: Float,
    val firstSeenMs: Long,
) {
    val kf = Kalman2D(x, y)
    var lastSeenMs = firstSeenMs; internal set
    var hits = 1; internal set
    var confidence = 0f; internal set
    /** Id of the deployment this unit belongs to (swarm units share one). */
    var deploymentId = -1; internal set

    val confirmed get() = hits >= Tracker.CONFIRM_HITS
    val x get() = kf.x
    val y get() = kf.y
}

data class Deployment(val id: Int, val label: String, val team: Team, val timestampMs: Long, val x: Float, val y: Float)

/**
 * Multi-object tracker over detections in tile space: greedy nearest-neighbour association
 * per (label, team), Kalman smoothing, and deployment events (one per card played, not per unit)
 * for elixir accounting.
 */
class Tracker {
    companion object {
        const val CONFIRM_HITS = 2
        const val LOST_AFTER_MS = 800L
        const val MAX_SPEED = 2.5f            // tiles/s, faster than any troop
        const val SWARM_WINDOW_MS = 1500L
        const val SWARM_RADIUS = 4f
    }

    private val tracks = ArrayList<Track>()
    private val recentDeployments = ArrayList<Deployment>()
    private var nextId = 1
    private var nextDeployment = 1
    private var lastTs = -1L

    val active: List<Track> get() = tracks.filter { it.confirmed }

    fun reset() {
        tracks.clear(); recentDeployments.clear(); lastTs = -1L
    }

    /** Returns deployments first confirmed on this frame. */
    fun update(detections: List<Detection>, tsMs: Long): List<Deployment> {
        val dt = if (lastTs < 0) 0f else ((tsMs - lastTs).coerceIn(0, 1000)) / 1000f
        lastTs = tsMs
        tracks.forEach { it.kf.predict(dt) }

        // Candidate pairs within the gate, cheapest first.
        data class Pair(val d: Int, val t: Track, val dist: Float)
        val pairs = ArrayList<Pair>()
        detections.forEachIndexed { i, det ->
            for (t in tracks) {
                if (t.label != det.label || t.team != det.team) continue
                val since = (tsMs - t.lastSeenMs).coerceAtLeast(0) / 1000f
                val gate = 1.2f + MAX_SPEED * since
                val dist = hypot(t.x - det.x, t.y - det.y)
                if (dist <= gate) pairs += Pair(i, t, dist)
            }
        }
        pairs.sortBy { it.dist }
        val usedDet = BooleanArray(detections.size)
        val usedTrack = HashSet<Int>()
        for (p in pairs) {
            if (usedDet[p.d] || p.t.id in usedTrack) continue
            usedDet[p.d] = true
            usedTrack += p.t.id
            val det = detections[p.d]
            p.t.kf.update(det.x, det.y)
            p.t.lastSeenMs = tsMs
            p.t.hits++
            p.t.confidence = 0.7f * p.t.confidence + 0.3f * det.confidence
        }
        detections.forEachIndexed { i, det ->
            if (!usedDet[i]) tracks += Track(nextId++, det.label, det.team, det.x, det.y, tsMs).also { it.confidence = det.confidence }
        }
        tracks.removeAll { tsMs - it.lastSeenMs > LOST_AFTER_MS }

        // Newly confirmed units → deployments (swarm units join a recent deployment of the same card).
        recentDeployments.removeAll { tsMs - it.timestampMs > SWARM_WINDOW_MS }
        val events = ArrayList<Deployment>()
        for (t in tracks) {
            if (!t.confirmed || t.deploymentId != -1) continue
            val joined = recentDeployments.firstOrNull {
                it.label == t.label && it.team == t.team && hypot(it.x - t.x, it.y - t.y) <= SWARM_RADIUS
            }
            if (joined != null) {
                t.deploymentId = joined.id
            } else {
                val d = Deployment(nextDeployment++, t.label, t.team, tsMs, t.x, t.y)
                t.deploymentId = d.id
                recentDeployments += d
                events += d
            }
        }
        return events
    }
}
