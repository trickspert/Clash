package com.aero.glasscam.ui.glass

import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Liquid Glass for Compose.
 *
 * The content behind the glass (the live camera viewfinder) is recorded once into [Backdrop.layer]
 * by [backdropSource]. Every glass element re-draws the part of that layer under itself into its
 * own layer, with a RenderEffect chain: Gaussian blur, then (Android 13+) an AGSL lens that bends
 * the image toward the rim with a little colour dispersion. Rim light and sheen are drawn on top.
 * Because the backdrop is a live RenderNode, the glass follows the preview every frame.
 */
@Stable
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Marks the content that glass elements will see through. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/** Visual knobs of one glass element. */
data class GlassStyle(
    val blur: Dp = 12.dp,
    /** 0..1 how strongly the rim bends the backdrop (Android 13+). */
    val refraction: Float = 1f,
    /** Base tint laid over the blurred backdrop. */
    val tint: Color = Color(0x22FFFFFF),
    /** Extra darkening, so white text stays readable over bright scenes. */
    val shade: Color = Color(0x1A000000),
    /** 0..1 rim light strength. */
    val rim: Float = 1f,
) {
    companion object {
        val Regular = GlassStyle()
        val Clear = GlassStyle(blur = 6.dp, tint = Color(0x10FFFFFF), shade = Color(0x0A000000))
        val Dark = GlassStyle(blur = 18.dp, tint = Color(0x14FFFFFF), shade = Color(0x55000000))
        val Selected = GlassStyle(blur = 10.dp, tint = Color(0x40FFFFFF), shade = Color(0x00000000), rim = 1.2f)
    }
}

fun Modifier.liquidGlass(backdrop: Backdrop, shape: Shape, style: GlassStyle = GlassStyle.Regular): Modifier = composed {
    val layer = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = Path().apply { addOutline(outline) }
            val corner = cornerRadius(outline, size)
            val blurPx = style.blur.toPx()
            val thickness = min(size.width, size.height) * 0.28f
            val strength = thickness * 0.55f * style.refraction
            val pad = (blurPx * 2f + strength + 4f).roundToInt()
            layer.renderEffect = glassEffect(size, pad.toFloat(), corner, blurPx, thickness, strength)
            val rimWidth = 1.dp.toPx()
            val rimBrush = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.55f * style.rim),
                0.35f to Color.White.copy(alpha = 0.10f * style.rim),
                0.65f to Color.White.copy(alpha = 0.06f * style.rim),
                1f to Color.White.copy(alpha = 0.32f * style.rim),
                start = Offset.Zero, end = Offset(size.width, size.height),
            )
            val sheen = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.16f * style.rim),
                0.45f to Color.Transparent,
                endY = size.height,
            )
            onDrawWithContent {
                val dx = position.x - backdrop.origin.x
                val dy = position.y - backdrop.origin.y
                layer.record(size = IntSize(size.width.roundToInt() + pad * 2, size.height.roundToInt() + pad * 2)) {
                    translate(pad - dx, pad - dy) { drawLayer(backdrop.layer) }
                }
                clipPath(path) {
                    translate(-pad.toFloat(), -pad.toFloat()) { drawLayer(layer) }
                    drawRect(style.shade)
                    drawRect(style.tint)
                    drawRect(sheen)
                }
                drawPath(path, rimBrush, style = Stroke(rimWidth))
                drawContent()
            }
        }
}

private fun cornerRadius(outline: Outline, size: Size): Float = when (outline) {
    is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
    is Outline.Rectangle -> 0f
    is Outline.Generic -> min(size.width, size.height) / 2f
}

private fun glassEffect(
    size: Size, pad: Float, corner: Float, blurPx: Float, thickness: Float, strength: Float,
): RenderEffect {
    val r = blurPx.coerceAtLeast(0.5f)
    val blur = android.graphics.RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || strength <= 0.5f) return blur.asComposeRenderEffect()
    val shader = RuntimeShader(REFRACTION_AGSL).apply {
        setFloatUniform("size", size.width, size.height)
        setFloatUniform("pad", pad)
        setFloatUniform("radius", corner.coerceAtMost(min(size.width, size.height) / 2f))
        setFloatUniform("thickness", thickness.coerceAtLeast(1f))
        setFloatUniform("strength", strength)
    }
    val lens = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
    // Chain: blur first (inner), then bend (outer).
    return android.graphics.RenderEffect.createChainEffect(lens, blur).asComposeRenderEffect()
}

private const val REFRACTION_AGSL = """
uniform shader content;
uniform float2 size;
uniform float pad;
uniform float radius;
uniform float thickness;
uniform float strength;

float sdRoundRect(float2 p, float2 hs, float r) {
    float2 q = abs(p) - hs + float2(r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 coord) {
    float2 hs = size * 0.5;
    float2 p = coord - float2(pad) - hs;
    float d = sdRoundRect(p, hs, radius);
    if (d > 0.0) {
        return content.eval(coord);
    }
    float e = 1.0;
    float2 g = float2(
        sdRoundRect(p + float2(e, 0.0), hs, radius) - sdRoundRect(p - float2(e, 0.0), hs, radius),
        sdRoundRect(p + float2(0.0, e), hs, radius) - sdRoundRect(p - float2(0.0, e), hs, radius));
    float2 n = g / max(length(g), 0.0001);
    float t = clamp(1.0 + d / thickness, 0.0, 1.0);
    float bend = t * t * t * strength;
    float2 o = n * bend;
    half4 base = content.eval(coord + o);
    half r = content.eval(coord + o * 1.15).r;
    half b = content.eval(coord + o * 0.85).b;
    return half4(r, base.g, b, base.a);
}
"""
