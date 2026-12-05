package com.sandbox.crhelper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sandbox.crhelper.LiveEngine
import com.sandbox.crhelper.RunState
import com.sandbox.crhelper.deck.Deck
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(
    decks: List<Deck>,
    canDrawOverlays: () -> Boolean,
    onRequestOverlay: () -> Unit,
    onStartCapture: () -> Unit,
    onStartSynthetic: () -> Unit,
    onStop: () -> Unit,
) {
    val prefs = Prefs(LocalContext.current)
    var deckId by remember { mutableStateOf(prefs.deckId) }
    var fps by remember { mutableFloatStateOf(prefs.fps.toFloat()) }
    var opacity by remember { mutableFloatStateOf(prefs.opacity) }
    var debug by remember { mutableStateOf(prefs.showDebug) }
    var rois by remember { mutableStateOf(prefs.showRois) }
    var autoPlay by remember { mutableStateOf(prefs.simAutoPlay) }
    var overlayOk by remember { mutableStateOf(canDrawOverlays()) }
    val run by LiveEngine.runState.collectAsState()
    val error by LiveEngine.lastError.collectAsState()
    val out by LiveEngine.output.collectAsState()

    // The overlay permission is granted on a system page; re-check while this screen is shown.
    LaunchedEffect(Unit) { while (true) { overlayOk = canDrawOverlays(); delay(1000) } }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("CR Helper (sandbox)", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Educational simulation. Using an assistant during real matches breaks Supercell's Terms of Service " +
                        "and can get the account banned. Use Synthetic mode or a private test setup.",
                    style = MaterialTheme.typography.bodySmall,
                )

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Status: ${run.name.lowercase()}", style = MaterialTheme.typography.titleSmall)
                        out?.let { Text("${it.placement.mode} · ${it.placement.reason}", style = MaterialTheme.typography.bodySmall) }
                        error?.let { Text("⚠ $it", color = MaterialTheme.colorScheme.error) }
                        if (!overlayOk) {
                            Spacer(Modifier.padding(4.dp))
                            OutlinedButton(onClick = onRequestOverlay) { Text("Grant overlay permission") }
                        }
                    }
                }

                Text("Deck", style = MaterialTheme.typography.titleMedium)
                decks.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = d.id == deckId, onClick = { deckId = d.id; prefs.deckId = d.id }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = d.id == deckId, onClick = { deckId = d.id; prefs.deckId = d.id })
                        Column {
                            Text(d.name)
                            Text(d.winCondition.summary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Text("Capture rate: ${fps.toInt()} FPS")
                Slider(value = fps, onValueChange = { fps = it; prefs.fps = it.toInt() }, valueRange = 15f..30f, steps = 14)
                Text("Overlay opacity: ${(opacity * 100).toInt()}% (capped at 80% on Android 12+ so taps pass through)")
                Slider(value = opacity, onValueChange = { opacity = it; prefs.opacity = it }, valueRange = 0.2f..1f)

                Toggle("Show tracked units", debug) { debug = it; prefs.showDebug = it }
                Toggle("Show screen ROIs (calibration)", rois) { rois = it; prefs.showRois = it }
                Toggle("Simulator plays recommendations", autoPlay) { autoPlay = it; prefs.simAutoPlay = it }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStartCapture, enabled = run == RunState.IDLE) { Text("Start capture") }
                    Button(onClick = onStartSynthetic, enabled = run == RunState.IDLE) { Text("Synthetic") }
                    OutlinedButton(onClick = onStop, enabled = run != RunState.IDLE) { Text("Stop") }
                }
                Text(
                    "Settings apply on the next start. Hide/show the overlay from the notification. " +
                        "Use \"Dump frame\" in the notification to save a frame for ROI calibration.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}
