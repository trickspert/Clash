package com.aero.arenacoach.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aero.arenacoach.analysis.CoachClient
import com.aero.arenacoach.analysis.CoachException
import com.aero.arenacoach.analysis.FrameExtractor
import com.aero.arenacoach.analysis.Report
import com.aero.arenacoach.data.Match
import com.aero.arenacoach.data.MatchStore
import com.aero.arenacoach.data.Prefs
import com.aero.arenacoach.record.RecordMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AnalysisState {
    data object Idle : AnalysisState
    data class Working(val step: String) : AnalysisState
    data class Error(val message: String) : AnalysisState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val store = MatchStore(app)
    val prefs = Prefs(app)

    private val _matches = MutableStateFlow<List<Match>>(emptyList())
    val matches: StateFlow<List<Match>> = _matches

    private val _analysis = MutableStateFlow<Map<String, AnalysisState>>(emptyMap())
    val analysis: StateFlow<Map<String, AnalysisState>> = _analysis

    private val jobs = HashMap<String, Job>()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch { _matches.value = withContext(Dispatchers.IO) { store.list() } }
    }

    fun report(id: String): Report? = store.loadReportJson(id)?.let { runCatching { Report.parse(it) }.getOrNull() }

    fun updateNotes(match: Match, notes: String, deck: String) {
        store.save(match.copy(notes = notes, deck = deck))
        refresh()
    }

    fun delete(id: String) {
        jobs.remove(id)?.cancel()
        store.delete(id)
        refresh()
    }

    private fun set(id: String, s: AnalysisState) {
        _analysis.value = _analysis.value + (id to s)
    }

    fun analyze(match: Match) {
        if (jobs[match.id]?.isActive == true) return
        val key = prefs.apiKey
        if (key.isBlank()) {
            set(match.id, AnalysisState.Error("Add your Anthropic API key in Settings first."))
            return
        }
        jobs[match.id] = viewModelScope.launch(Dispatchers.IO) {
            try {
                set(match.id, AnalysisState.Working("Reading video…"))
                val video = store.videoFile(match.id)
                val duration = FrameExtractor.durationSec(video).takeIf { it > 0 } ?: match.durationSec
                val plan = RecordMath.planSamples(duration, match.marksSec, prefs.maxFrames)
                val frames = FrameExtractor.extract(video, store.framesDir(match.id), plan) { d, t ->
                    set(match.id, AnalysisState.Working("Extracting frames $d/$t…"))
                }
                set(match.id, AnalysisState.Working("Coach is reviewing ${frames.size} frames (can take 1–3 min)…"))
                val coach = CoachClient(key)
                val json = try {
                    coach.analyze(frames, match.deck.ifBlank { prefs.deck }, match.notes, duration)
                } finally {
                    coach.close()
                }
                store.saveReport(match.id, json)
                set(match.id, AnalysisState.Idle)
                refresh()
            } catch (e: CoachException) {
                set(match.id, AnalysisState.Error(e.message ?: "Analysis failed."))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                set(match.id, AnalysisState.Error("Analysis failed: ${e.javaClass.simpleName}: ${e.message}"))
            }
        }
    }
}
