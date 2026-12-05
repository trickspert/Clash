package com.aero.arenacoach.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aero.arenacoach.analysis.Report
import com.aero.arenacoach.data.Match
import com.aero.arenacoach.record.RecState
import com.aero.arenacoach.record.RecordMath
import com.aero.arenacoach.record.RecorderService
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data class Detail(val id: String) : Screen
}

private val Gold = Color(0xFFF2B705)
private val Navy = Color(0xFF1B2A49)

@Composable
fun App(vm: MainViewModel, onStartRecording: () -> Unit, onMark: () -> Unit, onStop: () -> Unit) {
    val scheme = darkColorScheme(primary = Gold, onPrimary = Navy, background = Color(0xFF0F1626), surface = Color(0xFF16213A))
    MaterialTheme(colorScheme = scheme) {
        var screen by remember { mutableStateOf<Screen>(Screen.Home) }
        val rec by RecorderService.state.collectAsStateWithLifecycle()

        // When a recording finishes, jump straight to that match.
        LaunchedEffect(rec) {
            val r = rec
            if (r is RecState.Finished) {
                vm.refresh()
                screen = Screen.Detail(r.matchId)
                RecorderService.clearFinished()
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (val s = screen) {
                Screen.Home -> HomeScreen(vm, rec, onStartRecording, onMark, onStop,
                    openSettings = { screen = Screen.Settings }, openMatch = { screen = Screen.Detail(it) })
                Screen.Settings -> {
                    BackHandler { screen = Screen.Home }
                    SettingsScreen(vm) { screen = Screen.Home }
                }
                is Screen.Detail -> {
                    BackHandler { screen = Screen.Home }
                    DetailScreen(vm, s.id) { screen = Screen.Home }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    vm: MainViewModel, rec: RecState,
    onStartRecording: () -> Unit, onMark: () -> Unit, onStop: () -> Unit,
    openSettings: () -> Unit, openMatch: (String) -> Unit,
) {
    val matches by vm.matches.collectAsStateWithLifecycle()
    var deck by remember { mutableStateOf(vm.prefs.deck) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Arena Coach", fontWeight = FontWeight.Bold) },
                actions = { IconButton(onClick = openSettings) { Icon(Icons.Default.Settings, "Settings") } },
            )
        }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("How it works", fontWeight = FontWeight.Bold)
                        Text("1. Tap Start, allow screen recording, then open the game and play.")
                        Text("2. Right after a bad trade, pull down the notification and tap \"Mark mistake\".")
                        Text("3. When the match ends, tap Stop. Then tap Analyze for a coaching report: what went wrong, what to place, where, and when.")
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = deck,
                    onValueChange = { deck = it; vm.prefs.deck = it },
                    label = { Text("Your deck (8 cards, comma separated)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { RecorderCard(rec, onStartRecording, onMark, onStop) }
            if (vm.prefs.apiKey.isBlank()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF4A2A10))) {
                        Text("Add your Anthropic API key in Settings to enable analysis.",
                            Modifier.padding(16.dp).clickable { openSettings() })
                    }
                }
            }
            item { Text("Matches", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            if (matches.isEmpty()) item { Text("No recordings yet.", color = Color.Gray) }
            items(matches, key = { it.id }) { m -> MatchRow(vm, m) { openMatch(m.id) } }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun RecorderCard(rec: RecState, onStart: () -> Unit, onMark: () -> Unit, onStop: () -> Unit) {
    Card {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (rec) {
                is RecState.Recording -> {
                    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
                    LaunchedEffect(rec.startedElapsedMs) {
                        while (true) { now = android.os.SystemClock.elapsedRealtime(); delay(500) }
                    }
                    Text("● Recording  ${RecordMath.formatClock((now - rec.startedElapsedMs) / 1000.0)}",
                        color = Color(0xFFFF5252), fontWeight = FontWeight.Bold)
                    Text("${rec.marks} moment(s) marked")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onMark) { Text("Mark mistake") }
                        Button(onClick = onStop) { Text("Stop") }
                    }
                }
                is RecState.Failed -> {
                    Text(rec.message, color = Color(0xFFFF8A80))
                    Button(onClick = { RecorderService.clearFinished(); onStart() }) { Text("Start recording") }
                }
                else -> Button(onClick = onStart, Modifier.fillMaxWidth()) { Text("Start recording") }
            }
        }
    }
}

@Composable
private fun MatchRow(vm: MainViewModel, m: Match, onClick: () -> Unit) {
    val analysis by vm.analysis.collectAsStateWithLifecycle()
    val analyzed = remember(m.id, analysis) { vm.store.loadReportJson(m.id) != null }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(m.createdAtMs)),
                    fontWeight = FontWeight.Bold)
                Text("${RecordMath.formatClock(m.durationSec)} · ${m.marksSec.size} marks", color = Color.Gray)
            }
            val st = analysis[m.id]
            Text(
                when {
                    st is AnalysisState.Working -> "Analyzing…"
                    analyzed -> "Report ready"
                    else -> "Not analyzed"
                },
                color = if (analyzed) Gold else Color.Gray,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(vm: MainViewModel, back: () -> Unit) {
    var key by remember { mutableStateOf(vm.prefs.apiKey) }
    var frames by remember { mutableStateOf(vm.prefs.maxFrames.toFloat()) }
    var notes by remember { mutableStateOf(vm.prefs.playerLevelNotes) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = key, onValueChange = { key = it; vm.prefs.apiKey = it },
                label = { Text("Anthropic API key") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Text("Get a key at console.anthropic.com → API keys. It is stored only on this phone and sent only to api.anthropic.com. Each analysis costs a few cents to roughly $0.30 depending on frame count.",
                color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            Text("Frames per analysis: ${frames.toInt()}")
            Slider(value = frames, onValueChange = { frames = it; vm.prefs.maxFrames = it.toInt() }, valueRange = 8f..60f)
            Text("More frames = more detail, slower and pricier. 30 is a good default for a 3-minute match.",
                color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScreen(vm: MainViewModel, id: String, back: () -> Unit) {
    val ctx = LocalContext.current
    val matches by vm.matches.collectAsStateWithLifecycle()
    val analysisMap by vm.analysis.collectAsStateWithLifecycle()
    val match = matches.firstOrNull { it.id == id } ?: vm.store.load(id)
    val state = analysisMap[id] ?: AnalysisState.Idle
    val report = remember(id, state, matches) { vm.report(id) }
    var notes by remember(id) { mutableStateOf(match?.notes ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Match review") }, navigationIcon = {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { pad ->
        if (match == null) {
            Text("Match not found.", Modifier.padding(pad).padding(16.dp)); return@Scaffold
        }
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${RecordMath.formatClock(match.durationSec)} recorded · ${match.marksSec.size} marked moments" +
                    if (match.marksSec.isNotEmpty()) " (" + match.marksSec.joinToString { RecordMath.formatClock(it) } + ")" else "",
                color = Color.Gray)
            OutlinedTextField(
                value = notes, onValueChange = { notes = it },
                label = { Text("Notes for the coach (optional)") },
                placeholder = { Text("e.g. lost to a tank + support push on the left") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = state !is AnalysisState.Working,
                    onClick = { vm.updateNotes(match, notes, match.deck.ifBlank { vm.prefs.deck }); vm.analyze(match.copy(notes = notes)) },
                ) { Text(if (report == null) "Analyze" else "Re-analyze") }
                OutlinedButton(onClick = {
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", vm.store.videoFile(id))
                    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }) { Text("Watch") }
                TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = Color(0xFFFF8A80)) }
            }
            when (state) {
                is AnalysisState.Working -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(state.step)
                }
                is AnalysisState.Error -> Text(state.message, color = Color(0xFFFF8A80))
                AnalysisState.Idle -> {}
            }
            if (report != null) ReportView(vm, id, report)
            Spacer(Modifier.height(32.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this match?") },
            text = { Text("The recording and its report will be removed from this phone.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(id); back() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Gold)
            content()
        }
    }
}

@Composable
private fun ReportView(vm: MainViewModel, id: String, r: Report) {
    Section("Summary") {
        Text("Result: " + r.resultGuess.replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.Bold)
        Text(r.summary)
    }
    if (r.opponentDeckSeen.isNotEmpty() || r.playerDeckSeen.isNotEmpty()) Section("Cards seen") {
        if (r.playerDeckSeen.isNotEmpty()) Text("You: " + r.playerDeckSeen.joinToString())
        if (r.opponentDeckSeen.isNotEmpty()) Text("Opponent: " + r.opponentDeckSeen.joinToString())
    }
    if (r.keyMoments.isNotEmpty()) {
        Text("Key moments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        r.keyMoments.forEach { m -> MomentCard(vm, id, m) }
    }
    if (r.defensePlan.isNotEmpty()) Section("How to defend what you faced") {
        r.defensePlan.forEach { d ->
            Text(d.threat, fontWeight = FontWeight.Bold)
            Text("Answer: ${d.bestAnswer}")
            Text("Placement: ${d.placement}")
            Text("Timing: ${d.timing}", color = Color.LightGray)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
        }
    }
    if (r.elixirManagement.isNotBlank()) Section("Elixir") { Text(r.elixirManagement) }
    if (r.topTips.isNotEmpty()) Section("Top tips") { r.topTips.forEach { Text("• $it") } }
    if (r.confidenceNotes.isNotBlank()) Text(r.confidenceNotes, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MomentCard(vm: MainViewModel, id: String, m: Report.KeyMoment) {
    val bmp = remember(id, m.frameIndex) {
        vm.store.frameFile(id, m.frameIndex).takeIf { m.frameIndex >= 0 && it.exists() }
            ?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }
    }
    val sevColor = when (m.severity) { "critical" -> Color(0xFFFF5252); "major" -> Color(0xFFFFAB40); else -> Color(0xFF81C784) }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (bmp != null) {
                Image(bmp, "Frame at ${RecordMath.formatClock(m.timeSec)}",
                    Modifier.width(110.dp).heightIn(max = 220.dp), contentScale = ContentScale.Fit)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${RecordMath.formatClock(m.timeSec)} · ${m.severity.uppercase()}", color = sevColor, fontWeight = FontWeight.Bold)
                Text(m.whatHappened)
                Text("Better: ${m.betterPlay}", fontWeight = FontWeight.SemiBold)
                if (m.placementTip.isNotBlank()) Text("Place: ${m.placementTip}", color = Gold)
            }
        }
    }
}
