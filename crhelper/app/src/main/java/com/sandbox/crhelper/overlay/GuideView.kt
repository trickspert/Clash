package com.sandbox.crhelper.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import com.sandbox.crhelper.EngineOutput
import com.sandbox.crhelper.deck.Action
import com.sandbox.crhelper.deck.CardType
import com.sandbox.crhelper.deck.DeckDb
import com.sandbox.crhelper.decision.TilePoint
import com.sandbox.crhelper.vision.ArenaGeometry
import com.sandbox.crhelper.vision.ScreenLayout
import com.sandbox.crhelper.vision.Team
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-screen, non-touchable drawing layer: ghost card sprite on the recommended tile, threat
 * path and placement arrow, elixir cost badge and a cooldown ring that fills until "play now".
 * Coordinates: normalised frame coordinates × screen size (the capture mirrors the whole display).
 */
class GuideView(context: Context, private val db: DeckDb, private val layout: ScreenLayout) : View(context) {

    private val screen = com.sandbox.crhelper.capture.ScreenSize.real(context)

    private val geometry = ArenaGeometry(layout.arena)
    private var out: EngineOutput? = null
    var showDebug = true
    var showRois = false

    // Cooldown ring bookkeeping: restart when the recommendation changes.
    private var ringKey = ""
    private var ringStart = 0L
    private var ringDue = 0L

    private val density = resources.displayMetrics.density
    private val loc = IntArray(2)
    private val icons = HashMap<String, Bitmap?>()

    private val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3 * density; color = Color.argb(220, 255, 70, 70)
        pathEffect = DashPathEffect(floatArrayOf(10 * density, 6 * density), 0f)
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4 * density; color = Color.argb(240, 255, 214, 0); strokeCap = Paint.Cap.ROUND
    }
    private val ghostFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ghostStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * density; color = Color.WHITE }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(196, 64, 220) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val ringBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * density; color = Color.argb(90, 255, 255, 255) }
    private val ringFg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * density; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val roiPaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = Color.CYAN }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 170 }

    fun update(o: EngineOutput?) {
        out = o
        val p = o?.placement
        val key = if (p == null) "" else "${p.card}@${p.tileX},${p.tileY}"
        if (key != ringKey) {
            ringKey = key
            ringStart = SystemClock.uptimeMillis()
            ringDue = ringStart + (p?.placeInMs ?: 0)
        }
        invalidate()
    }

    private fun sx(nx: Float): Float = nx * screenW() - loc[0]
    private fun sy(ny: Float): Float = ny * screenH() - loc[1]
    private fun screenW() = screen.first
    private fun screenH() = screen.second

    private fun tileToScreen(x: Float, y: Float): Pair<Float, Float> {
        val (nx, ny) = geometry.toNorm(x, y)
        return sx(nx) to sy(ny)
    }

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(loc)
        if (showRois) drawRois(canvas)
        val o = out ?: return
        val p = o.placement
        val tile = geometry.tileSizeNorm()
        val tilePx = tile.first * screenW()

        if (showDebug) o.snapshot?.tracks?.forEach { t ->
            val (x, y) = tileToScreen(t.x, t.y)
            dot.color = if (t.team == Team.ENEMY) Color.rgb(255, 60, 60) else Color.rgb(60, 140, 255)
            canvas.drawCircle(x, y, 5 * density, dot)
            text.textSize = 10 * density
            canvas.drawText(db.card(t.label)?.name ?: t.label, x, y - 8 * density, text)
        }

        if (p.threatPath.size >= 2) drawPolyline(canvas, p.threatPath, pathPaint)

        val card = p.card ?: return
        if (p.action == Action.WAIT) return
        val (gx, gy) = tileToScreen(p.tileX.toFloat(), p.tileY.toFloat())
        val r = (tilePx * 1.3f).coerceAtLeast(18 * density)

        // Arrow: threat → tile when defending; tile → enemy side when pushing.
        val threatPos = p.threatPath.firstOrNull()
        if (p.action == Action.DEFEND && threatPos != null) {
            val (tx, ty) = tileToScreen(threatPos.x, threatPos.y)
            drawArrow(canvas, tx, ty, gx, gy - r)
        } else if (p.action == Action.PUSH || p.action == Action.SPELL) {
            val (ex, ey) = tileToScreen(p.tileX.toFloat(), (p.tileY + 6).coerceAtMost(31).toFloat())
            drawArrow(canvas, gx, gy - r, ex, ey)
        }

        // Ghost sprite.
        val info = db.card(card)
        ghostFill.color = when (info?.type) {
            CardType.SPELL -> Color.argb(110, 255, 140, 0)
            CardType.BUILDING -> Color.argb(110, 150, 150, 150)
            else -> Color.argb(110, 60, 160, 255)
        }
        if (info?.type == CardType.SPELL && info.spellRadius > 0f) {
            canvas.drawCircle(gx, gy, info.spellRadius * tilePx, ghostFill)
        }
        canvas.drawCircle(gx, gy, r, ghostFill)
        icon(card)?.let { bmp ->
            val dst = RectF(gx - r * 0.75f, gy - r * 0.95f, gx + r * 0.75f, gy + r * 0.95f)
            canvas.drawBitmap(bmp, null, dst, bitmapPaint)
        } ?: run {
            text.textSize = r * 0.7f
            canvas.drawText(initials(info?.name ?: card), gx, gy + r * 0.25f, text)
        }
        canvas.drawCircle(gx, gy, r, ghostStroke)

        // Cooldown ring: fills from the moment the recommendation appeared until it is due.
        val now = SystemClock.uptimeMillis()
        val ring = RectF(gx - r - 6 * density, gy - r - 6 * density, gx + r + 6 * density, gy + r + 6 * density)
        canvas.drawArc(ring, 0f, 360f, false, ringBg)
        val total = (ringDue - ringStart).coerceAtLeast(1)
        val frac = if (now >= ringDue) 1f else (now - ringStart).toFloat() / total
        ringFg.color = if (frac >= 1f) Color.rgb(60, 220, 90) else Color.rgb(255, 170, 0)
        canvas.drawArc(ring, -90f, 360f * frac, false, ringFg)
        text.textSize = 11 * density
        canvas.drawText(if (frac >= 1f) "NOW" else String.format(java.util.Locale.US, "%.1fs", (ringDue - now) / 1000f), gx, ring.bottom + 14 * density, text)
        if (frac < 1f) postInvalidateOnAnimation()

        // Elixir cost badge.
        val bx = gx - r * 0.8f
        val by = gy - r * 0.8f
        canvas.drawCircle(bx, by, 11 * density, badgePaint)
        text.textSize = 13 * density
        canvas.drawText(p.elixirCost.toString(), bx, by + 4.5f * density, text)
    }

    private fun drawRois(canvas: Canvas) {
        val rects = listOf(layout.arena, layout.elixirBar, layout.elixirDigit, layout.timer, layout.nextCard) +
            layout.handSlots + layout.towerLabels.values
        for (n in rects) canvas.drawRect(sx(n.left), sy(n.top), sx(n.right), sy(n.bottom), roiPaint)
    }

    private fun drawPolyline(canvas: Canvas, pts: List<TilePoint>, paint: Paint) {
        val path = Path()
        pts.forEachIndexed { i, p ->
            val (x, y) = tileToScreen(p.x, p.y)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, paint)
    }

    private fun drawArrow(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        canvas.drawLine(x0, y0, x1, y1, arrowPaint)
        val a = atan2(y1 - y0, x1 - x0)
        val h = 14 * density
        canvas.drawLine(x1, y1, x1 - h * cos(a - 0.5f), y1 - h * sin(a - 0.5f), arrowPaint)
        canvas.drawLine(x1, y1, x1 - h * cos(a + 0.5f), y1 - h * sin(a + 0.5f), arrowPaint)
    }

    private fun icon(id: String): Bitmap? = icons.getOrPut(id) {
        try { context.assets.open("cards/$id.png").use { BitmapFactory.decodeStream(it) } } catch (_: java.io.IOException) { null }
    }

    private fun initials(name: String) = name.split(' ', '.', '-').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()
}
