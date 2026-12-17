package com.aero.glasscam.ui

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aero.glasscam.camera.CameraSession
import com.aero.glasscam.data.AspectMode
import com.aero.glasscam.data.CaptureMode
import com.aero.glasscam.data.FlashMode
import com.aero.glasscam.data.LutEntry
import com.aero.glasscam.data.TimerMode
import com.aero.glasscam.look.DigicamStyle
import com.aero.glasscam.look.ImageMath
import com.aero.glasscam.look.LookParams
import com.aero.glasscam.look.Lut3D
import com.aero.glasscam.ui.glass.Backdrop
import com.aero.glasscam.ui.glass.GlassStyle
import com.aero.glasscam.ui.glass.liquidGlass
import java.util.Locale
import kotlin.math.roundToInt

// ------------------------------------------------------------------ swatches

private const val SW = 72
private const val SH = 48

/** A small synthetic scene (sky, skin, foliage, grey ramp) that shows what a look does to colour. */
private val SWATCH_SOURCE: IntArray by lazy {
    IntArray(SW * SH) { i ->
        val x = i % SW
        val y = i / SW
        val u = x / (SW - 1f)
        val v = y / (SH - 1f)
        var r: Float; var g: Float; var b: Float
        if (v < 0.45f) { // sky
            r = 0.35f + 0.35f * v; g = 0.55f + 0.2f * v; b = 0.85f - 0.1f * u
        } else if (v > 0.85f) { // grey ramp
            r = u; g = u; b = u
        } else if (u < 0.5f) { // foliage
            r = 0.18f + 0.15f * u; g = 0.42f + 0.1f * v; b = 0.16f
        } else { // warm skin / sunset
            r = 0.88f; g = 0.62f - 0.1f * (v - 0.45f); b = 0.48f - 0.05f * u
        }
        val dx = u - 0.72f; val dy = v - 0.32f
        if (dx * dx + dy * dy < 0.012f) { r = 1f; g = 0.86f; b = 0.55f } // sun
        (0xFF shl 24) or ((r * 255).roundToInt().coerceIn(0, 255) shl 16) or
            ((g * 255).roundToInt().coerceIn(0, 255) shl 8) or (b * 255).roundToInt().coerceIn(0, 255)
    }
}

/** Renders the swatch scene through [lut] (or a digicam [look]) on the CPU. Call off the main thread. */
fun renderSwatch(lut: Lut3D?, look: LookParams = LookParams.NEUTRAL): ImageBitmap {
    val out = IntArray(SW * SH)
    ImageMath.process(SWATCH_SOURCE, out, SW, SH, lut, 1f, look, 7)
    return Bitmap.createBitmap(out, SW, SH, Bitmap.Config.ARGB_8888).asImageBitmap()
}

// ------------------------------------------------------------------ LUT panel

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LutPanel(
    backdrop: Backdrop,
    luts: List<LutEntry>,
    selectedId: String?,
    mix: Float,
    swatches: Map<String, ImageBitmap>,
    onSelect: (String?) -> Unit,
    onMix: (Float) -> Unit,
    onImport: () -> Unit,
    onDelete: (LutEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.liquidGlass(backdrop, shape, GlassStyle.Dark).padding(vertical = 10.dp)) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "original") {
                LutChip("Original", swatches[ORIGINAL], selectedId == null, onClick = { onSelect(null) })
            }
            items(luts, key = { it.id }) { e ->
                LutChip(
                    e.name, swatches[e.id], selectedId == e.id,
                    onClick = { onSelect(e.id) },
                    onLongClick = if (e.imported) ({ onDelete(e) }) else null,
                )
            }
            item(key = "import") {
                val interaction = remember { MutableInteractionSource() }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(SW.dp * 0.8f, SH.dp * 0.8f).clip(RoundedCornerShape(10.dp))
                            .background(Color(0x22FFFFFF)).glassClick(interaction, onImport),
                        contentAlignment = Alignment.Center,
                    ) { Icon(GlassIcons.Plus, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.height(4.dp))
                    Text("Import .cube", color = Color.White, fontSize = 10.sp)
                }
            }
        }
        if (selectedId != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Intensity", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                Slider(
                    value = mix, onValueChange = onMix,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp).height(28.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White, activeTrackColor = SystemYellow,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                    ),
                )
                Text("${(mix * 100).roundToInt()}", color = SystemYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(28.dp), textAlign = TextAlign.End)
            }
        }
    }
}

const val ORIGINAL = "original"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LutChip(name: String, swatch: ImageBitmap?, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick),
    ) {
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier.size(SW.dp * 0.8f, SH.dp * 0.8f).clip(shape)
                .border(if (selected) 2.dp else 0.5.dp, if (selected) SystemYellow else Color.White.copy(alpha = 0.3f), shape),
        ) {
            if (swatch != null) Image(swatch, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
        Spacer(Modifier.height(4.dp))
        Text(
            name, color = if (selected) SystemYellow else Color.White, fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(SW.dp * 0.8f), textAlign = TextAlign.Center,
        )
    }
}

// ------------------------------------------------------------------ digicam panel

@Composable
fun DigicamPanel(
    backdrop: Backdrop,
    selected: DigicamStyle,
    swatches: Map<String, ImageBitmap>,
    dateStamp: Boolean,
    movie: Boolean,
    enabled: Boolean,
    onSelect: (DigicamStyle) -> Unit,
    onToggleStamp: () -> Unit,
    onToggleMovie: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(DigicamStyle.entries, key = { it.name }) { s ->
                val isSel = s == selected
                val shape = RoundedCornerShape(18.dp)
                val interaction = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .liquidGlass(backdrop, shape, if (isSel) GlassStyle.Selected else GlassStyle.Dark)
                        .border(if (isSel) 1.5.dp else 0.dp, if (isSel) SystemYellow else Color.Transparent, shape)
                        .glassClick(interaction) { if (enabled) onSelect(s) }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val sw = swatches["digi:${s.name}"]
                    Box(Modifier.size(40.dp, 30.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x33000000))) {
                        if (sw != null) Image(sw, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(s.title, color = if (isSel) SystemYellow else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("${s.era} · ${s.megapixels}", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallToggle(backdrop, GlassIcons.Calendar, if (dateStamp) "Date on" else "Date off", dateStamp, onToggleStamp)
            SmallToggle(backdrop, GlassIcons.Film, if (movie) "Movie" else "Photo", movie, onToggleMovie)
        }
    }
}

@Composable
private fun SmallToggle(backdrop: Backdrop, icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .liquidGlass(backdrop, CircleShape, if (on) GlassStyle.Selected else GlassStyle.Regular)
            .clip(CircleShape)
            .glassClick(interaction, onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) SystemYellow else Color.White, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (on) SystemYellow else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

// ------------------------------------------------------------------ options sheet (swipe up)

/** The swipe-up grid of labelled settings, housed in glass. */
@Composable
fun OptionsSheet(backdrop: Backdrop, session: CameraSession, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val tiles = buildList {
        add(Tile(
            when (session.flash) { FlashMode.AUTO -> GlassIcons.BoltOutline; FlashMode.ON -> GlassIcons.Bolt; FlashMode.OFF -> GlassIcons.BoltOff },
            "Flash", session.flash.label, session.flash != FlashMode.OFF,
        ) { session.cycleFlash() })
        if (session.mode != CaptureMode.DIGICAM) {
            add(Tile(GlassIcons.Aspect, "Format", session.aspect.label, session.aspect != AspectMode.R4_3) {
                session.selectAspect(AspectMode.entries[(session.aspect.ordinal + 1) % AspectMode.entries.size])
            })
        }
        add(Tile(GlassIcons.Timer, "Timer", session.timer.label, session.timer != TimerMode.OFF) {
            session.selectTimer(TimerMode.entries[(session.timer.ordinal + 1) % TimerMode.entries.size])
        })
        add(Tile(GlassIcons.Grid, "Grid", if (session.grid) "On" else "Off", session.grid) { session.toggleGrid() })
        add(Tile(GlassIcons.Mirror, "Mirror Front", if (session.mirrorFront) "On" else "Off", session.mirrorFront) { session.toggleMirror() })
        if (session.exposureStep > 0f) {
            val ev = session.exposureEv
            add(Tile(GlassIcons.Sun, "Exposure", String.format(Locale.US, "%+.1f", ev), ev != 0f) { session.applyExposureIndex(0) })
        }
        if (session.mode == CaptureMode.VIDEO) {
            add(Tile(GlassIcons.Hd, "Resolution", if (session.video4k) "4K" else "HD", session.video4k) { session.toggleVideo4k() })
        }
        if (session.mode == CaptureMode.DIGICAM) {
            add(Tile(GlassIcons.Calendar, "Date Stamp", if (session.dateStamp) "On" else "Off", session.dateStamp) { session.toggleDateStamp() })
            add(Tile(GlassIcons.Film, "Movie", if (session.digicamMovie) "On" else "Off", session.digicamMovie) { session.toggleDigicamMovie() })
        }
    }
    val shape = RoundedCornerShape(30.dp)
    Column(modifier.liquidGlass(backdrop, shape, GlassStyle.Dark).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Camera Controls", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 6.dp))
            GlassIconButton(backdrop, GlassIcons.ChevronDown, onClose, size = 32.dp)
        }
        Spacer(Modifier.height(10.dp))
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                row.forEach { t -> OptionTile(backdrop, t, Modifier.weight(1f)) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private class Tile(val icon: ImageVector, val label: String, val value: String, val active: Boolean, val onClick: () -> Unit)

@Composable
private fun OptionTile(backdrop: Backdrop, t: Tile, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .height(78.dp)
            .liquidGlass(backdrop, shape, if (t.active) GlassStyle.Selected else GlassStyle.Regular)
            .clip(shape)
            .glassClick(interaction, t.onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(t.icon, null, tint = if (t.active) SystemYellow else Color.White, modifier = Modifier.size(20.dp))
        Column {
            Text(t.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(t.value, color = if (t.active) SystemYellow else Color.White.copy(alpha = 0.65f), fontSize = 11.sp, maxLines = 1)
        }
    }
}
