package com.aero.glasscam.ui

import android.view.HapticFeedbackConstants
import android.view.Surface
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.aero.glasscam.camera.CameraSession
import com.aero.glasscam.camera.ZoomMath
import com.aero.glasscam.data.AspectMode
import com.aero.glasscam.data.CaptureMode
import com.aero.glasscam.data.FlashMode
import com.aero.glasscam.look.DateStamp
import com.aero.glasscam.look.DigicamStyle
import com.aero.glasscam.ui.glass.Backdrop
import com.aero.glasscam.ui.glass.GlassStyle
import com.aero.glasscam.ui.glass.backdropSource
import com.aero.glasscam.ui.glass.liquidGlass
import com.aero.glasscam.ui.glass.rememberBackdrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** Eased, log-space zoom animation driven by the display frame clock; haptic tick on lens stops. */
class ZoomController(private val session: CameraSession, private val scope: CoroutineScope, private val tick: () -> Unit) {
    private var job: Job? = null

    fun animateTo(target: Float, durationMs: Float = 340f) {
        job?.cancel()
        val from = session.zoom
        if (abs(from - target) < 0.001f) return
        job = scope.launch {
            val start = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val t = ((now - start) / 1_000_000f / durationMs).coerceIn(0f, 1f)
                apply(ZoomMath.interpolate(from, target, t))
                if (t >= 1f) break
            }
        }
    }

    fun set(z: Float) {
        job?.cancel()
        apply(z)
    }

    private fun apply(z: Float) {
        val prev = session.zoom
        session.setZoomRatio(z)
        if (ZoomMath.crossedStop(prev, session.zoom, session.stops)) tick()
    }
}

private data class FocusUi(val point: Offset, val locked: Boolean, val id: Long)

private fun iconRotationFor(rotation: Int): Float = when (rotation) {
    Surface.ROTATION_90 -> 90f
    Surface.ROTATION_270 -> -90f
    Surface.ROTATION_180 -> 180f
    else -> 0f
}

@Composable
fun CameraScreen(session: CameraSession, onImportLut: () -> Unit) {
    val backdrop = rememberBackdrop()
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val density = LocalDensity.current
    val zoomCtl = remember(session) { ZoomController(session, scope) { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } }
    val iconRotation by animateFloatAsState(iconRotationFor(session.deviceRotation), spring(dampingRatio = 0.75f, stiffness = 180f), label = "iconRot")

    var lutOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var dialVisible by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<FocusUi?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var freeze by remember { mutableStateOf<ImageBitmap?>(null) }
    val freezeAlpha = remember { Animatable(0f) }
    val blink = remember { Animatable(0f) }
    // Exposure drag accumulates in EV so small moves are not lost to the camera's EV step rounding.
    val evAccum = remember { floatArrayOf(0f) }

    // ---- swatches for the LUT strip and digicam cards, rendered off the main thread
    val swatches = remember { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(session.luts) {
        val missing = session.luts.filter { it.id !in swatches }
        val have = swatches.keys.toSet()
        val rendered = withContext(Dispatchers.Default) {
            buildMap {
                if (ORIGINAL !in have) put(ORIGINAL, renderSwatch(null))
                DigicamStyle.entries.forEach { s ->
                    val k = "digi:${s.name}"
                    if (k !in have) put(k, renderSwatch(null, s.look))
                }
                missing.forEach { e -> runCatching { renderSwatch(e.lut) }.onSuccess { put(e.id, it) } }
            }
        }
        swatches.putAll(rendered)
    }

    // ---- freeze-frame blur while the camera rebinds (mode / lens / format change)
    fun withFreeze(action: () -> Unit) {
        val bmp = runCatching { previewView?.bitmap }.getOrNull()
        if (bmp != null) {
            freeze = bmp.asImageBitmap()
            scope.launch {
                freezeAlpha.snapTo(1f)
                delay(380)
                freezeAlpha.animateTo(0f, tween(320))
                freeze = null
            }
        }
        action()
    }

    LaunchedEffect(session.shutterTick) {
        if (session.shutterTick > 0) {
            blink.snapTo(0.9f)
            blink.animateTo(0f, tween(240))
        }
    }
    LaunchedEffect(session.message) {
        if (session.message != null) { delay(3200); session.message = null }
    }
    LaunchedEffect(focus?.id, session.exposureIndex) {
        val f = focus ?: return@LaunchedEffect
        if (!f.locked) { delay(2800); if (focus?.id == f.id) focus = null }
    }

    val isDigi = session.mode == CaptureMode.DIGICAM
    val modes = CaptureMode.entries
    val selectMode: (CaptureMode) -> Unit = { m ->
        if (m != session.mode) withFreeze { session.selectMode(m) }
        lutOpen = false
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val screenW = maxWidth
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val aspect = if (isDigi) AspectMode.R4_3 else session.aspect
        val vfHeight = if (aspect == AspectMode.R16_9) screenW * (16f / 9f) else screenW * (4f / 3f)
        val vfTop = if (aspect == AspectMode.R16_9) topInset else topInset + 52.dp
        val swipePx = with(density) { 56.dp.toPx() }
        val evPerPx = 1f / with(density) { 140.dp.toPx() }
        val dialSpanPx = with(density) { screenW.toPx() } * 2.2f

        // ================= everything the glass sees through
        Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
            val gestures = rememberUpdatedState(
                ViewfinderGestures(
                    onTap = { p ->
                        focus = FocusUi(p, false, System.nanoTime())
                        session.focusAt(p.x, p.y, lock = false)
                        evAccum[0] = 0f
                        lutOpen = false; optionsOpen = false
                    },
                    onLongPress = { p ->
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        focus = FocusUi(p, true, System.nanoTime())
                        session.focusAt(p.x, p.y, lock = true)
                    },
                    onPinch = { z -> dialVisible = false; zoomCtl.set(session.zoom * z) },
                    onVerticalDrag = { dy ->
                        if (focus != null && session.exposureStep > 0f) {
                            val lo = session.exposureMin * session.exposureStep
                            val hi = session.exposureMax * session.exposureStep
                            evAccum[0] = (evAccum[0] - dy * evPerPx).coerceIn(lo, hi)
                            session.setExposureEv(evAccum[0])
                        }
                    },
                    onVerticalEnd = { total ->
                        if (focus == null || session.exposureStep <= 0f) {
                            if (total < -swipePx) optionsOpen = true
                            if (total > swipePx) { optionsOpen = false; lutOpen = false }
                        }
                    },
                    onHorizontalEnd = { total ->
                        if (!session.recording && abs(total) > swipePx) {
                            val i = modes.indexOf(session.mode) + if (total < 0) 1 else -1
                            if (i in modes.indices) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                selectMode(modes[i])
                            }
                        }
                    },
                ),
            )
            Box(
                Modifier
                    .offset { IntOffset(0, vfTop.roundToPx()) }
                    .size(screenW, vfHeight)
                    .clipToBounds()
                    .viewfinderGestures(gestures),
            ) {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            // TextureView-backed, so the preview can be recorded into the glass backdrop.
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            previewView = this
                            session.attach(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (session.grid) GridOverlay()
                if (aspect == AspectMode.R1_1) SquareMask()
                if (isDigi) DigicamOsd(session.digicam, session.dateStamp, session.isVideo, session.recording, session.recordSeconds)
                freeze?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = freezeAlpha.value }.blur(28.dp),
                    )
                }
                focus?.let { FocusIndicator(it, session.exposureEv, session.exposureStep > 0f) }
                if (focus?.locked == true) {
                    Text(
                        "AE/AF LOCK", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                            .background(SystemYellow, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (session.countdown > 0) {
                    AnimatedVisibility(true, enter = scaleIn() + fadeIn(), modifier = Modifier.align(Alignment.Center)) {
                        Text(
                            "${session.countdown}", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Light,
                            modifier = Modifier.rotate(iconRotation),
                        )
                    }
                }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = blink.value }.background(Color.Black))
            }
        }

        // ================= top bar
        Row(
            Modifier.fillMaxWidth().padding(top = topInset + 4.dp, start = 16.dp, end = 16.dp).height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(
                backdrop,
                when (session.flash) { FlashMode.AUTO -> GlassIcons.BoltOutline; FlashMode.ON -> GlassIcons.Bolt; FlashMode.OFF -> GlassIcons.BoltOff },
                onClick = { session.cycleFlash() },
                tint = if (session.flash == FlashMode.ON) SystemYellow else Color.White,
                rotation = iconRotation,
                badge = if (session.flash == FlashMode.AUTO) "A" else null,
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (session.recording) RecordingPill(backdrop, session.recordSeconds)
            }
            if (!isDigi) {
                GlassIconButton(
                    backdrop, GlassIcons.Sparkle,
                    onClick = { lutOpen = !lutOpen; optionsOpen = false },
                    tint = if (session.lutId != null) SystemYellow else Color.White,
                    rotation = iconRotation,
                    style = if (lutOpen) GlassStyle.Selected else GlassStyle.Regular,
                )
                Spacer(Modifier.width(10.dp))
            }
            GlassIconButton(
                backdrop, if (optionsOpen) GlassIcons.ChevronDown else GlassIcons.ChevronUp,
                onClick = { optionsOpen = !optionsOpen; lutOpen = false },
                rotation = iconRotation,
                style = if (optionsOpen) GlassStyle.Selected else GlassStyle.Regular,
            )
        }

        // message toast
        AnimatedVisibility(
            session.message != null,
            enter = fadeIn() + slideInVertically { -it }, exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset + 56.dp, start = 24.dp, end = 24.dp),
        ) {
            Text(
                session.message ?: "", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.liquidGlass(backdrop, CircleShape, GlassStyle.Dark).padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }

        // ================= bottom stack
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottomInset + 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(
                lutOpen && !isDigi && !optionsOpen,
                enter = fadeIn(tween(180)) + slideInVertically { it / 3 },
                exit = fadeOut(tween(140)) + slideOutVertically { it / 3 },
            ) {
                LutPanel(
                    backdrop, session.luts, session.lutId, session.lutMix, swatches,
                    onSelect = { session.selectLut(it) },
                    onMix = { session.updateLutMix(it) },
                    onImport = onImportLut,
                    onDelete = { session.deleteLut(it) },
                    modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp),
                )
            }
            AnimatedVisibility(isDigi && !optionsOpen, enter = fadeIn(), exit = fadeOut()) {
                DigicamPanel(
                    backdrop, session.digicam, swatches, session.dateStamp, session.digicamMovie,
                    enabled = !session.recording,
                    onSelect = { session.selectDigicam(it) },
                    onToggleStamp = { session.toggleDateStamp() },
                    onToggleMovie = { withFreeze { session.toggleDigicamMovie() } },
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
            AnimatedVisibility(
                optionsOpen,
                enter = fadeIn(tween(200)) + slideInVertically { it / 4 },
                exit = fadeOut(tween(150)) + slideOutVertically { it / 4 },
            ) {
                OptionsSheet(
                    backdrop, session, onClose = { optionsOpen = false },
                    modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
                )
            }

            Box(Modifier.height(64.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (dialVisible) {
                    ZoomDial(
                        backdrop, session.zoom, session.minZoom, session.maxZoom, session.stops, dialSpanPx,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )
                }
                ZoomBar(
                    backdrop, session.stops, session.zoom, iconRotation,
                    onStop = { zoomCtl.animateTo(it) },
                    onDragStart = { dialVisible = true },
                    onDrag = { dx ->
                        val pos = ZoomMath.zoomToDial(session.zoom, session.minZoom, session.maxZoom) - dx / dialSpanPx
                        zoomCtl.set(ZoomMath.dialToZoom(pos, session.minZoom, session.maxZoom))
                    },
                    onDragEnd = { scope.launch { delay(900); dialVisible = false } },
                    modifier = Modifier.graphicsLayer { alpha = if (dialVisible) 0f else 1f },
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 30.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val thumb = remember(session.thumbnail) { session.thumbnail?.asImageBitmap() }
                ThumbnailButton(backdrop, thumb, iconRotation) { session.openLast() }
                ShutterButton(backdrop, video = session.isVideo, recording = session.recording, busy = session.busy > 0) {
                    lutOpen = false; optionsOpen = false
                    session.shutter()
                }
                GlassIconButton(
                    backdrop, GlassIcons.Flip,
                    onClick = { withFreeze { session.flipCamera() } },
                    size = 50.dp, rotation = iconRotation,
                )
            }
            Spacer(Modifier.height(14.dp))
            ModeSelector(backdrop, session.mode, enabled = !session.recording, onSelect = selectMode)
        }
    }
}

// ------------------------------------------------------------------ viewfinder parts

private class ViewfinderGestures(
    val onTap: (Offset) -> Unit,
    val onLongPress: (Offset) -> Unit,
    val onPinch: (Float) -> Unit,
    val onVerticalDrag: (Float) -> Unit,
    val onVerticalEnd: (Float) -> Unit,
    val onHorizontalEnd: (Float) -> Unit,
)

/**
 * One gesture recogniser for the viewfinder: tap = focus, long press = AE/AF lock, pinch = zoom,
 * vertical drag = exposure (after a tap) or swipe up/down for the controls sheet, horizontal
 * swipe = change mode. Pinch and drags consume their events so they never also fire a tap.
 */
private fun Modifier.viewfinderGestures(g: androidx.compose.runtime.State<ViewfinderGestures>): Modifier = this
    .pointerInput(Unit) {
        detectTapGestures(onTap = { g.value.onTap(it) }, onLongPress = { g.value.onLongPress(it) })
    }
    .pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var kind = 0 // 0 undecided, 1 pinch, 2 horizontal, 3 vertical
            var total = Offset.Zero
            while (true) {
                val ev = awaitPointerEvent()
                val pressed = ev.changes.count { it.pressed }
                if (pressed == 0) break
                if (pressed >= 2) {
                    kind = 1
                    val z = ev.calculateZoom()
                    if (z != 1f) g.value.onPinch(z)
                    ev.changes.forEach { it.consume() }
                } else if (kind != 1) {
                    val pan = ev.calculatePan()
                    total += pan
                    if (kind == 0 && total.getDistance() > slop) kind = if (abs(total.x) > abs(total.y)) 2 else 3
                    if (kind == 3) g.value.onVerticalDrag(pan.y)
                    if (kind != 0) ev.changes.forEach { it.consume() }
                }
            }
            when (kind) {
                2 -> g.value.onHorizontalEnd(total.x)
                3 -> g.value.onVerticalEnd(total.y)
            }
        }
    }

@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.35f)
        val w = 0.7.dp.toPx()
        for (i in 1..2) {
            val x = size.width * i / 3f
            val y = size.height * i / 3f
            drawLine(c, Offset(x, 0f), Offset(x, size.height), w)
            drawLine(c, Offset(0f, y), Offset(size.width, y), w)
        }
    }
}

@Composable
private fun SquareMask() {
    Canvas(Modifier.fillMaxSize()) {
        val bar = (size.height - size.width) / 2f
        if (bar > 0f) {
            drawRect(Color.Black.copy(alpha = 0.78f), size = androidx.compose.ui.geometry.Size(size.width, bar))
            drawRect(Color.Black.copy(alpha = 0.78f), topLeft = Offset(0f, size.height - bar), size = androidx.compose.ui.geometry.Size(size.width, bar))
        }
    }
}

@Composable
private fun FocusIndicator(f: FocusUi, ev: Float, exposure: Boolean) {
    val density = LocalDensity.current
    val scale = remember(f.id) { Animatable(1.45f) }
    LaunchedEffect(f.id) { scale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 500f)) }
    val box = 76.dp
    val boxPx = with(density) { box.toPx() }
    Box(
        Modifier
            .offset { IntOffset((f.point.x - boxPx / 2).roundToInt(), (f.point.y - boxPx / 2).roundToInt()) }
            .size(box + 34.dp, box)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(boxPx / 2 / (boxPx + with(density) { 34.dp.toPx() }), 0.5f) },
    ) {
        Canvas(Modifier.size(box)) {
            val s = 1.2.dp.toPx()
            drawRect(SystemYellow, style = Stroke(s))
            val t = 6.dp.toPx()
            drawLine(SystemYellow, Offset(size.width / 2, 0f), Offset(size.width / 2, t), s)
            drawLine(SystemYellow, Offset(size.width / 2, size.height), Offset(size.width / 2, size.height - t), s)
            drawLine(SystemYellow, Offset(0f, size.height / 2), Offset(t, size.height / 2), s)
            drawLine(SystemYellow, Offset(size.width, size.height / 2), Offset(size.width - t, size.height / 2), s)
        }
        if (exposure) {
            // sun slider: moves up with positive EV
            val travel = with(density) { 34.dp.toPx() }
            val y = (-ev / 2f * travel).coerceIn(-travel, travel)
            Canvas(Modifier.offset(x = box + 10.dp).size(16.dp, box)) {
                drawLine(SystemYellow.copy(alpha = 0.6f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height / 2 + y - 10.dp.toPx()), 1.dp.toPx())
                drawLine(SystemYellow.copy(alpha = 0.6f), Offset(size.width / 2, size.height / 2 + y + 10.dp.toPx()), Offset(size.width / 2, size.height), 1.dp.toPx())
            }
            Icon(
                GlassIcons.Sun, null, tint = SystemYellow,
                modifier = Modifier.offset { IntOffset((boxPx + with(density) { 10.dp.toPx() }).roundToInt(), (boxPx / 2 + y - with(density) { 8.dp.toPx() }).roundToInt()) }.size(16.dp),
            )
        }
    }
}

/** The LCD overlay of an old digicam: battery, resolution, shots left, date stamp, REC. */
@Composable
private fun DigicamOsd(style: DigicamStyle, stamp: Boolean, movie: Boolean, recording: Boolean, seconds: Long) {
    val osd = TextStyle(
        color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
        shadow = Shadow(Color.Black, Offset(1.5f, 1.5f), 2f),
    )
    // Shots left on a 256 MB card at ~0.25 bytes/pixel JPEG, purely for the look.
    val shots = (256_000_000L / (style.width.toLong() * style.height / 4)).coerceAtMost(9999)
    Box(Modifier.fillMaxSize().padding(12.dp)) {
        Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(22.dp, 11.dp)) {
                val s = 1.3.dp.toPx()
                drawRect(Color.White, topLeft = Offset(0f, 0f), size = androidx.compose.ui.geometry.Size(size.width - 3.dp.toPx(), size.height), style = Stroke(s))
                drawRect(Color.White, topLeft = Offset(size.width - 3.dp.toPx(), size.height * 0.3f), size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height * 0.4f))
                val cell = (size.width - 3.dp.toPx() - 4 * s) / 3f
                for (i in 0 until 3) drawRect(Color.White, topLeft = Offset(2 * s + i * (cell + s * 0.3f), 2 * s), size = androidx.compose.ui.geometry.Size(cell - s * 0.3f, size.height - 4 * s))
            }
            Spacer(Modifier.width(8.dp))
            Text(if (movie) "480p ${if (style.fpsCap > 0) style.fpsCap else 30}fps" else "${style.width}x${style.height}", style = osd)
        }
        Text(if (movie) "MOVIE" else "[ $shots ]", style = osd, modifier = Modifier.align(Alignment.TopEnd))
        if (recording) {
            Text(
                String.format(java.util.Locale.US, "● REC %02d:%02d", seconds / 60, seconds % 60),
                style = osd.copy(color = RecordRed), modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
    if (stamp && !movie) {
        val color = style.stampColor.toInt()
        Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas { DateStamp.drawCorner(it.nativeCanvas, size.width.toInt(), size.height.toInt(), color) }
        }
    }
}
