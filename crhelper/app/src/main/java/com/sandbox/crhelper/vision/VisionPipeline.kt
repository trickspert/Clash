package com.sandbox.crhelper.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import com.sandbox.crhelper.deck.Deck
import com.sandbox.crhelper.deck.DeckDb
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc

/**
 * Frame → [FrameState].
 *
 *  1. OpenCV: RGBA frame → Mat; elixir bar fill from an HSV mask; team colour of health bars.
 *  2. TFLite YOLOv8-nano on the arena crop → units in tile coordinates (if a model is bundled).
 *  3. Card matcher on the 4 hand slots (if card templates are bundled).
 *  4. ML Kit OCR, throttled to [ocrIntervalMs], on one composite strip of the small text ROIs
 *     (elixir digit, timer, 6 tower labels) so it costs one recognizer call.
 *
 * Every step degrades independently: what can't be read is null in the FrameState and listed in
 * FrameState.notes. Colour thresholds and ROIs are UNVERIFIED defaults (see layout.json).
 * Not thread-safe: call [process] from one analysis thread.
 */
class VisionPipeline(
    context: Context,
    private val layout: ScreenLayout,
    private val db: DeckDb,
    private val ocrIntervalMs: Long = 300,
) : AutoCloseable {

    companion object {
        private const val TAG = "VisionPipeline"
        // HSV (OpenCV: H 0..180). Elixir bar magenta; health bars red (enemy) / blue (ally). UNVERIFIED.
        private val ELIXIR_LO = Scalar(135.0, 80.0, 80.0)
        private val ELIXIR_HI = Scalar(170.0, 255.0, 255.0)
        private val RED1_LO = Scalar(0.0, 120.0, 100.0)
        private val RED1_HI = Scalar(10.0, 255.0, 255.0)
        private val RED2_LO = Scalar(170.0, 120.0, 100.0)
        private val RED2_HI = Scalar(180.0, 255.0, 255.0)
        private val BLUE_LO = Scalar(100.0, 120.0, 100.0)
        private val BLUE_HI = Scalar(125.0, 255.0, 255.0)
        private const val OCR_ROW_H = 40
        private const val OCR_GAP = 20
    }

    val openCvReady: Boolean = OpenCVLoader.initLocal().also { if (!it) Log.e(TAG, "OpenCV failed to load") }
    private val detector: YoloDetector? = YoloDetector.create(context)
    private val matcher: CardMatcher? = if (openCvReady) CardMatcher(context) else null
    private val ocr = TextOcr()
    private val geometry = ArenaGeometry(layout.arena)
    private val clock = MatchClock()

    // Reused buffers.
    private val rgba = Mat()
    private val rgb = Mat()
    private val hsv = Mat()
    private val mask = Mat()
    private val mask2 = Mat()
    private val colSum = Mat()

    // OCR cache (refreshed every ocrIntervalMs).
    private var lastOcrAt = 0L
    private var ocrDigit: Int? = null
    private var ocrTime: Int? = null
    private var ocrOvertime = false
    private var ocrTowers = Towers()

    val detectorAvailable get() = detector != null

    fun resetMatch() { clock.reset(); lastOcrAt = 0L; ocrDigit = null; ocrTime = null; ocrOvertime = false; ocrTowers = Towers() }

    fun process(frame: Bitmap, tsMs: Long, deck: Deck, masks: List<RectN>): FrameState {
        val notes = ArrayList<String>()
        val w = frame.width
        val h = frame.height

        var t = SystemClock.elapsedRealtimeNanos()
        var elixirBar: Float? = null
        if (openCvReady) {
            Utils.bitmapToMat(frame, rgba)
            elixirBar = readElixirBar(w, h)
        } else notes += "OpenCV unavailable"
        val preMs = msSince(t)

        t = SystemClock.elapsedRealtimeNanos()
        val detections = if (detector != null) detectUnits(frame, w, h, masks) else { notes += "no detector model"; emptyList() }
        val detectMs = msSince(t)

        t = SystemClock.elapsedRealtimeNanos()
        var hand: List<String?> = List(4) { null }
        if (matcher != null) {
            matcher.loadDeck(deck.cards)
            if (matcher.templateCount > 0) {
                val subs = layout.handSlots.mapNotNull { roi(it, w, h) }.map { rgba.submat(it) }
                if (subs.size == 4) hand = matcher.match(subs)
                subs.forEach { it.release() }
            } else notes += "no card templates"
        }
        val matchMs = msSince(t)

        t = SystemClock.elapsedRealtimeNanos()
        if (tsMs - lastOcrAt >= ocrIntervalMs) {
            lastOcrAt = tsMs
            try { runOcr(frame, w, h) } catch (e: Exception) { notes += "OCR failed: ${e.javaClass.simpleName}" }
        }
        val ocrMs = msSince(t)

        val overtime = clock.update(ocrTime, ocrOvertime)
        return FrameState(
            timestampMs = tsMs,
            elixir = TextParsers.fuseElixir(elixirBar, ocrDigit),
            hand = hand,
            nextCard = null,
            towers = ocrTowers,
            timeLeftSec = ocrTime,
            overtime = overtime,
            detections = detections,
            source = "capture",
            timings = StageTimings(preprocessMs = preMs, detectMs = detectMs, ocrMs = ocrMs, matchMs = matchMs),
            notes = notes,
        )
    }

    // ------------------------------------------------------------------ elixir

    private fun readElixirBar(w: Int, h: Int): Float? {
        val r = roi(layout.elixirBar, w, h) ?: return null
        val sub = rgba.submat(r)
        Imgproc.cvtColor(sub, rgb, Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
        Core.inRange(hsv, ELIXIR_LO, ELIXIR_HI, mask)
        Core.reduce(mask, colSum, 0, Core.REDUCE_SUM, CvType.CV_32S)
        val sums = IntArray(r.width)
        colSum.get(0, 0, sums)
        sub.release()
        val minFilled = 255 * r.height * 0.4
        return TextParsers.elixirFromBar(BooleanArray(sums.size) { sums[it] >= minFilled })
    }

    // ------------------------------------------------------------------ units

    private fun detectUnits(frame: Bitmap, w: Int, h: Int, masks: List<RectN>): List<Detection> {
        val arenaPx = roi(layout.arena, w, h) ?: return emptyList()
        val crop = Rect(arenaPx.x, arenaPx.y, arenaPx.x + arenaPx.width, arenaPx.y + arenaPx.height)
        return detector!!.detect(frame, crop).mapNotNull { b ->
            // Ground contact point: bottom-centre, slightly up (sprites stand on their shadow).
            val nx = (b.left + b.right) / 2f / w
            val ny = (b.bottom - (b.bottom - b.top) * 0.2f) / h
            if (masks.any { nx in it.left..it.right && ny in it.top..it.bottom }) return@mapNotNull null // our overlay
            val (card, labelTeam) = YoloDecoder.splitLabel(b.label)
            if (db.card(card) == null) return@mapNotNull null
            val (rx, ry) = geometry.toTile(nx, ny)
            val (tx, ty) = geometry.clampTile(rx, ry)
            val team = labelTeam ?: barTeam(b, w, h) ?: if (ty > 16.5f) Team.ENEMY else Team.ALLY
            Detection(card, team, tx, ty, b.score)
        }
    }

    /** Health-bar colour in a strip just above the box. */
    private fun barTeam(b: PixelBox, w: Int, h: Int): Team? {
        if (!openCvReady) return null
        val bh = b.bottom - b.top
        val top = (b.top - bh * 0.25f).toInt().coerceIn(0, h - 2)
        val bottom = (b.top + bh * 0.05f).toInt().coerceIn(top + 1, h - 1)
        val left = b.left.toInt().coerceIn(0, w - 2)
        val right = b.right.toInt().coerceIn(left + 1, w - 1)
        val sub = rgba.submat(top, bottom, left, right)
        Imgproc.cvtColor(sub, rgb, Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
        Core.inRange(hsv, RED1_LO, RED1_HI, mask)
        Core.inRange(hsv, RED2_LO, RED2_HI, mask2)
        val red = Core.countNonZero(mask) + Core.countNonZero(mask2)
        Core.inRange(hsv, BLUE_LO, BLUE_HI, mask)
        val blue = Core.countNonZero(mask)
        sub.release()
        return YoloDecoder.teamFromBarColor(red, blue)
    }

    // ------------------------------------------------------------------ OCR

    private val ocrKeys = listOf("elixir_digit", "timer") + ScreenLayout.TOWER_KEYS
    private val ocrPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var strip: Bitmap? = null

    private fun runOcr(frame: Bitmap, w: Int, h: Int) {
        val rois = listOf(layout.elixirDigit, layout.timer) + ScreenLayout.TOWER_KEYS.map { layout.towerLabels.getValue(it) }
        val rects = rois.map { roi(it, w, h) }
        val widths = rects.map { r -> if (r == null) 0 else (r.width * OCR_ROW_H / r.height.toFloat()).toInt().coerceAtMost(480) }
        val stripW = (widths.maxOrNull() ?: 0) + 2 * OCR_GAP
        val stripH = rois.size * (OCR_ROW_H + OCR_GAP) + OCR_GAP
        val bmp = strip?.takeIf { it.width == stripW && it.height == stripH }
            ?: Bitmap.createBitmap(stripW, stripH, Bitmap.Config.ARGB_8888).also { strip?.recycle(); strip = it }
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        rects.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            val y = OCR_GAP + i * (OCR_ROW_H + OCR_GAP)
            c.drawBitmap(frame, Rect(r.x, r.y, r.x + r.width, r.y + r.height),
                RectF(OCR_GAP.toFloat(), y.toFloat(), (OCR_GAP + widths[i]).toFloat(), (y + OCR_ROW_H).toFloat()), ocrPaint)
        }

        val texts = Array(rois.size) { StringBuilder() }
        for (line in ocr.recognize(bmp)) {
            val idx = ((line.box.exactCenterY() - OCR_GAP / 2f) / (OCR_ROW_H + OCR_GAP)).toInt()
            if (idx in texts.indices) texts[idx].append(line.text).append(' ')
        }
        val byKey = ocrKeys.zip(texts.map { it.toString() }).toMap()

        ocrDigit = TextParsers.parseInt(byKey.getValue("elixir_digit"), 0..10)
        val timerText = byKey.getValue("timer")
        ocrTime = TextParsers.parseClock(timerText) ?: ocrTime
        if (timerText.contains("overtime", ignoreCase = true)) ocrOvertime = true
        fun hp(k: String) = TextParsers.parseInt(byKey.getValue(k), 1..9999)
        ocrTowers = Towers(hp("enemy_left"), hp("enemy_king"), hp("enemy_right"), hp("own_left"), hp("own_king"), hp("own_right"))
    }

    // ------------------------------------------------------------------ util

    private fun roi(n: RectN, w: Int, h: Int): org.opencv.core.Rect? {
        val l = (n.left * w).toInt().coerceIn(0, w - 1)
        val t = (n.top * h).toInt().coerceIn(0, h - 1)
        val r = (n.right * w).toInt().coerceIn(l + 1, w)
        val b = (n.bottom * h).toInt().coerceIn(t + 1, h)
        if (r - l < 2 || b - t < 2) return null
        return org.opencv.core.Rect(l, t, r - l, b - t)
    }

    private fun msSince(startNs: Long) = (SystemClock.elapsedRealtimeNanos() - startNs) / 1e6f

    override fun close() {
        detector?.close()
        matcher?.close()
        ocr.close()
        strip?.recycle()
        listOf(rgba, rgb, hsv, mask, mask2, colSum).forEach { it.release() }
    }
}
