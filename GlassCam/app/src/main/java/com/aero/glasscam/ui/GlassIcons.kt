package com.aero.glasscam.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Thin-stroke icons in the spirit of the iOS camera, drawn as vectors (no icon font needed). */
object GlassIcons {

    private fun icon(name: String, filled: Boolean = false, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = if (filled) SolidColor(Color.White) else null,
                stroke = if (filled) null else SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    val Bolt = icon("bolt", filled = true) {
        moveTo(13.2f, 2.5f); lineTo(5.2f, 13.4f); lineTo(11.2f, 13.4f); lineTo(10.4f, 21.5f)
        lineTo(18.6f, 10.4f); lineTo(12.6f, 10.4f); close()
    }

    val BoltOutline = icon("bolt_outline") {
        moveTo(13.2f, 2.5f); lineTo(5.2f, 13.4f); lineTo(11.2f, 13.4f); lineTo(10.4f, 21.5f)
        lineTo(18.6f, 10.4f); lineTo(12.6f, 10.4f); close()
    }

    val BoltOff = icon("bolt_off") {
        moveTo(13.2f, 2.5f); lineTo(5.2f, 13.4f); lineTo(11.2f, 13.4f); lineTo(10.4f, 21.5f)
        lineTo(18.6f, 10.4f); lineTo(12.6f, 10.4f); close()
        moveTo(4f, 4f); lineTo(20f, 20f)
    }

    val Flip = icon("flip") {
        moveTo(19.5f, 11f)
        arcTo(7.5f, 7.5f, 0f, false, false, 6.2f, 7.2f)
        moveTo(6.2f, 7.2f); lineTo(6.0f, 3.8f)
        moveTo(6.2f, 7.2f); lineTo(9.5f, 6.6f)
        moveTo(4.5f, 13f)
        arcTo(7.5f, 7.5f, 0f, false, false, 17.8f, 16.8f)
        moveTo(17.8f, 16.8f); lineTo(18.0f, 20.2f)
        moveTo(17.8f, 16.8f); lineTo(14.5f, 17.4f)
    }

    val ChevronUp = icon("chevron_up") { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }
    val ChevronDown = icon("chevron_down") { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }

    val Sparkle = icon("sparkle", filled = true) {
        moveTo(10f, 3f); lineTo(11.6f, 8.4f); lineTo(17f, 10f); lineTo(11.6f, 11.6f)
        lineTo(10f, 17f); lineTo(8.4f, 11.6f); lineTo(3f, 10f); lineTo(8.4f, 8.4f); close()
        moveTo(18f, 14f); lineTo(18.8f, 16.2f); lineTo(21f, 17f); lineTo(18.8f, 17.8f)
        lineTo(18f, 20f); lineTo(17.2f, 17.8f); lineTo(15f, 17f); lineTo(17.2f, 16.2f); close()
    }

    val Timer = icon("timer") {
        moveTo(12f, 21f)
        arcTo(8f, 8f, 0f, true, true, 12.01f, 21f)
        moveTo(12f, 13f); lineTo(12f, 8.5f)
        moveTo(12f, 13f); lineTo(15f, 15f)
        moveTo(10f, 2.5f); lineTo(14f, 2.5f)
    }

    val Grid = icon("grid") {
        moveTo(5f, 4f); lineTo(19f, 4f); quadTo(20f, 4f, 20f, 5f); lineTo(20f, 19f); quadTo(20f, 20f, 19f, 20f)
        lineTo(5f, 20f); quadTo(4f, 20f, 4f, 19f); lineTo(4f, 5f); quadTo(4f, 4f, 5f, 4f); close()
        moveTo(9.33f, 4f); lineTo(9.33f, 20f)
        moveTo(14.66f, 4f); lineTo(14.66f, 20f)
        moveTo(4f, 9.33f); lineTo(20f, 9.33f)
        moveTo(4f, 14.66f); lineTo(20f, 14.66f)
    }

    val Aspect = icon("aspect") {
        moveTo(6f, 4f); lineTo(18f, 4f); quadTo(20f, 4f, 20f, 6f); lineTo(20f, 18f); quadTo(20f, 20f, 18f, 20f)
        lineTo(6f, 20f); quadTo(4f, 20f, 4f, 18f); lineTo(4f, 6f); quadTo(4f, 4f, 6f, 4f); close()
        moveTo(8f, 8f); lineTo(8f, 11f); moveTo(8f, 8f); lineTo(11f, 8f)
        moveTo(16f, 16f); lineTo(16f, 13f); moveTo(16f, 16f); lineTo(13f, 16f)
    }

    val Mirror = icon("mirror") {
        moveTo(12f, 3f); lineTo(12f, 21f)
        moveTo(9f, 7f); lineTo(3.5f, 17f); lineTo(9f, 17f); close()
        moveTo(15f, 7f); lineTo(20.5f, 17f); lineTo(15f, 17f); close()
    }

    val Sun = icon("sun") {
        moveTo(12f, 16f)
        arcTo(4f, 4f, 0f, true, true, 12.01f, 16f)
        moveTo(12f, 2.5f); lineTo(12f, 4.5f)
        moveTo(12f, 19.5f); lineTo(12f, 21.5f)
        moveTo(2.5f, 12f); lineTo(4.5f, 12f)
        moveTo(19.5f, 12f); lineTo(21.5f, 12f)
        moveTo(5.3f, 5.3f); lineTo(6.7f, 6.7f)
        moveTo(17.3f, 17.3f); lineTo(18.7f, 18.7f)
        moveTo(5.3f, 18.7f); lineTo(6.7f, 17.3f)
        moveTo(17.3f, 6.7f); lineTo(18.7f, 5.3f)
    }

    val Calendar = icon("calendar") {
        moveTo(5f, 5f); lineTo(19f, 5f); quadTo(20f, 5f, 20f, 6f); lineTo(20f, 19f); quadTo(20f, 20f, 19f, 20f)
        lineTo(5f, 20f); quadTo(4f, 20f, 4f, 19f); lineTo(4f, 6f); quadTo(4f, 5f, 5f, 5f); close()
        moveTo(4f, 9.5f); lineTo(20f, 9.5f)
        moveTo(8f, 3f); lineTo(8f, 6.5f)
        moveTo(16f, 3f); lineTo(16f, 6.5f)
    }

    val Film = icon("film") {
        moveTo(5f, 4f); lineTo(19f, 4f); quadTo(20f, 4f, 20f, 5f); lineTo(20f, 19f); quadTo(20f, 20f, 19f, 20f)
        lineTo(5f, 20f); quadTo(4f, 20f, 4f, 19f); lineTo(4f, 5f); quadTo(4f, 4f, 5f, 4f); close()
        moveTo(8f, 4f); lineTo(8f, 20f)
        moveTo(16f, 4f); lineTo(16f, 20f)
        moveTo(4f, 12f); lineTo(8f, 12f)
        moveTo(16f, 12f); lineTo(20f, 12f)
    }

    val Plus = icon("plus") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    val Close = icon("close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }

    val Hd = icon("hd") {
        moveTo(5f, 6f); lineTo(19f, 6f); quadTo(21f, 6f, 21f, 8f); lineTo(21f, 16f); quadTo(21f, 18f, 19f, 18f)
        lineTo(5f, 18f); quadTo(3f, 18f, 3f, 16f); lineTo(3f, 8f); quadTo(3f, 6f, 5f, 6f); close()
        moveTo(7f, 9f); lineTo(7f, 15f); moveTo(10.5f, 9f); lineTo(10.5f, 15f); moveTo(7f, 12f); lineTo(10.5f, 12f)
        moveTo(13.5f, 9f); lineTo(13.5f, 15f); lineTo(15f, 15f); quadTo(18f, 15f, 18f, 12f); quadTo(18f, 9f, 15f, 9f); close()
    }
}
