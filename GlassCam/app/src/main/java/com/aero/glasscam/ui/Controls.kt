package com.aero.glasscam.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.Image
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aero.glasscam.camera.ZoomMath
import com.aero.glasscam.data.CaptureMode
import com.aero.glasscam.ui.glass.Backdrop
import com.aero.glasscam.ui.glass.GlassStyle
import com.aero.glasscam.ui.glass.liquidGlass
import kotlin.math.abs

val SystemYellow = Color(0xFFFFD60A)
val RecordRed = Color(0xFFFF3B30)

/** Click with a light haptic and no ripple (glass reacts by scaling instead). */
@Composable
fun Modifier.glassClick(interaction: MutableInteractionSource, onClick: () -> Unit): Modifier {
    val view = LocalView.current
    return this.clickable(interactionSource = interaction, indication = null) {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        onClick()
    }
}

@Composable
fun GlassIconButton(
    backdrop: Backdrop,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    tint: Color = Color.White,
    rotation: Float = 0f,
    style: GlassStyle = GlassStyle.Regular,
    badge: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.88f else 1f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "press")
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .liquidGlass(backdrop, CircleShape, style)
            .clip(CircleShape)
            .glassClick(interaction, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.rotate(rotation), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.46f))
            if (badge != null) {
                Text(
                    badge, color = tint, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(start = 18.dp, top = 14.dp),
                )
            }
        }
    }
}

/** Gallery thumbnail in a glass rounded square. */
@Composable
fun ThumbnailButton(backdrop: Backdrop, image: ImageBitmap?, rotation: Float, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, spring(dampingRatio = 0.6f), label = "thumb")
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .size(50.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; rotationZ = rotation }
            .liquidGlass(backdrop, shape, GlassStyle.Regular)
            .clip(shape)
            .glassClick(interaction, onClick)
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                image, contentDescription = "Last capture", contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)),
            )
        }
    }
}

/**
 * Shutter: subtle glass ring around a white disc (photo) or red disc (video). While recording,
 * the red disc morphs into a rounded square. A thin spinner shows photos still processing.
 */
@Composable
fun ShutterButton(backdrop: Backdrop, video: Boolean, recording: Boolean, busy: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.88f else 1f, spring(dampingRatio = 0.5f, stiffness = 700f), label = "shutter")
    val inner by animateDpAsState(if (video && recording) 28.dp else 62.dp, spring(dampingRatio = 0.7f, stiffness = 400f), label = "inner")
    val corner by animateDpAsState(if (video && recording) 7.dp else 31.dp, spring(dampingRatio = 0.7f, stiffness = 400f), label = "corner")
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")

    Box(
        Modifier
            .size(80.dp)
            .liquidGlass(backdrop, CircleShape, GlassStyle.Clear)
            .clip(CircleShape)
            .glassClick(interaction, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(80.dp)) {
            val r = size.minDimension / 2f - 3.dp.toPx()
            drawCircle(Color.White.copy(alpha = 0.92f), radius = r, style = Stroke(2.5.dp.toPx()))
            if (busy) {
                drawArc(
                    SystemYellow, startAngle = angle, sweepAngle = 70f, useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                    style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Box(
            Modifier
                .size(inner)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(corner))
                .background(if (video) RecordRed else Color.White),
        )
    }
}

/**
 * Lens buttons in a glass capsule (".6  1×  2  3  5"). Tap jumps with an eased log-space zoom;
 * dragging sideways on the capsule opens the fine zoom dial.
 */
@Composable
fun ZoomBar(
    backdrop: Backdrop,
    stops: List<Float>,
    zoom: Float,
    rotation: Float,
    onStop: (Float) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (stops.size < 2) return
    val active = ZoomMath.activeIndex(stops, zoom)
    Row(
        modifier
            .liquidGlass(backdrop, CircleShape, GlassStyle.Regular)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { onDragStart() },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                    onHorizontalDrag = { change, delta -> change.consume(); onDrag(delta) },
                )
            }
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        stops.forEachIndexed { i, stop ->
            val isActive = i == active
            val interaction = remember { MutableInteractionSource() }
            val pillScale by animateFloatAsState(if (isActive) 1f else 0.82f, spring(dampingRatio = 0.6f), label = "pill")
            Box(
                Modifier
                    .height(34.dp)
                    .widthIn(min = 34.dp)
                    .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                    .clip(CircleShape)
                    .background(if (isActive) Color(0x73000000) else Color(0x26000000))
                    .glassClick(interaction) { onStop(stop) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    ZoomMath.label(if (isActive) zoom else stop, isActive),
                    color = if (isActive) SystemYellow else Color.White,
                    fontSize = if (isActive) 12.sp else 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.rotate(rotation),
                )
            }
        }
    }
}

/** The fine zoom dial: a log-scale ruler that slides under a fixed yellow index. */
@Composable
fun ZoomDial(backdrop: Backdrop, zoom: Float, min: Float, max: Float, stops: List<Float>, spanPx: Float, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.height(64.dp).liquidGlass(backdrop, shape, GlassStyle.Dark)) {
        Canvas(Modifier.matchParentSize()) {
            val cx = size.width / 2f
            val pos = ZoomMath.zoomToDial(zoom, min, max)
            val baseY = size.height - 10.dp.toPx()
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.White.toArgb(); textSize = 11.dp.toPx(); textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val ticks = 240
            for (i in 0..ticks) {
                val p = i / ticks.toFloat()
                val x = cx + (p - pos) * spanPx
                if (x < 0f || x > size.width) continue
                val z = ZoomMath.dialToZoom(p, min, max)
                val major = stops.any { abs(it - z) / it < 0.012f }
                val h = if (major) 16.dp.toPx() else 8.dp.toPx()
                val fade = 1f - (abs(x - cx) / cx).coerceIn(0f, 1f) * 0.8f
                drawLine(Color.White.copy(alpha = 0.75f * fade), Offset(x, baseY - h), Offset(x, baseY), strokeWidth = 1.2.dp.toPx())
            }
            for (s in stops) {
                val x = cx + (ZoomMath.zoomToDial(s, min, max) - pos) * spanPx
                if (x < 0f || x > size.width) continue
                drawIntoCanvas { it.nativeCanvas.drawText(ZoomMath.label(s, false), x, baseY - 22.dp.toPx(), textPaint) }
            }
            drawLine(SystemYellow, Offset(cx, 6.dp.toPx()), Offset(cx, baseY + 2.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
        Text(
            ZoomMath.label(zoom, true), color = SystemYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 8.dp, vertical = 1.dp),
        )
    }
}

/** Mode labels in a glass capsule below the shutter; the selected one is yellow. */
@Composable
fun ModeSelector(backdrop: Backdrop, mode: CaptureMode, enabled: Boolean, onSelect: (CaptureMode) -> Unit) {
    Row(
        Modifier
            .liquidGlass(backdrop, CircleShape, GlassStyle.Regular)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaptureMode.entries.forEach { m ->
            val selected = m == mode
            val interaction = remember { MutableInteractionSource() }
            val bg by animateFloatAsState(if (selected) 1f else 0f, tween(220), label = "modebg")
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f * bg))
                    .glassClick(interaction) { if (enabled) onSelect(m) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    m.label,
                    color = if (selected) SystemYellow else Color.White.copy(alpha = if (enabled) 0.95f else 0.4f),
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
                )
            }
        }
    }
}

/** Red recording time pill: "● 00:12". */
@Composable
fun RecordingPill(backdrop: Backdrop, seconds: Long) {
    val blink = rememberInfiniteTransition(label = "rec")
    val a by blink.animateFloat(1f, 0.2f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "dot")
    Row(
        Modifier
            .liquidGlass(backdrop, CircleShape, GlassStyle.Regular)
            .background(RecordRed.copy(alpha = 0.75f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).graphicsLayer { alpha = a }.background(Color.White, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            String.format(java.util.Locale.US, "%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60),
            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium,
        )
    }
}
