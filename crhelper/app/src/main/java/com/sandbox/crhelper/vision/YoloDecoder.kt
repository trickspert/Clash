package com.sandbox.crhelper.vision

/** Box in model-input pixels (letterboxed square), plus class. */
data class RawBox(val cx: Float, val cy: Float, val w: Float, val h: Float, val cls: Int, val score: Float) {
    val left get() = cx - w / 2
    val top get() = cy - h / 2
    val right get() = cx + w / 2
    val bottom get() = cy + h / 2
}

/** Letterbox transform used to fit a crop into the square model input. */
data class Letterbox(val scale: Float, val padX: Float, val padY: Float) {
    /** Model-input pixel → crop pixel. */
    fun unmapX(x: Float) = (x - padX) / scale
    fun unmapY(y: Float) = (y - padY) / scale

    companion object {
        fun fit(srcW: Int, srcH: Int, dst: Int): Letterbox {
            val s = minOf(dst.toFloat() / srcW, dst.toFloat() / srcH)
            return Letterbox(s, (dst - srcW * s) / 2f, (dst - srcH * s) / 2f)
        }
    }
}

/**
 * Decodes the raw output of a YOLOv8 TFLite export (`yolo export format=tflite`, no NMS baked in).
 *
 * Output tensor is [1, 4 + nc, N] (channels-first, the Ultralytics default) or [1, N, 4 + nc].
 * Box coordinates are cx, cy, w, h; Ultralytics TFLite exports emit them normalised to 0..1,
 * older ones in input pixels. Both are handled: values ≤ 2 are treated as normalised.
 */
object YoloDecoder {

    fun decode(
        out: FloatArray,
        shape: IntArray,
        numClasses: Int,
        inputSize: Int,
        scoreThreshold: Float,
    ): List<RawBox> {
        require(shape.size == 3 && shape[0] == 1) { "Expected [1, a, b] output, got ${shape.contentToString()}" }
        val ch = 4 + numClasses
        val channelsFirst = when {
            shape[1] == ch -> true
            shape[2] == ch -> false
            else -> throw IllegalArgumentException("Output ${shape.contentToString()} does not match $numClasses classes")
        }
        val n = if (channelsFirst) shape[2] else shape[1]
        fun at(c: Int, i: Int) = if (channelsFirst) out[c * n + i] else out[i * ch + c]

        // Decide coordinate units once per tensor, from the largest box extent.
        var maxCoord = 0f
        for (i in 0 until n) maxCoord = maxOf(maxCoord, at(0, i), at(1, i))
        val k = if (maxCoord <= 2f) inputSize.toFloat() else 1f

        val boxes = ArrayList<RawBox>()
        for (i in 0 until n) {
            var best = -1
            var bestScore = scoreThreshold
            for (c in 0 until numClasses) {
                val s = at(4 + c, i)
                if (s > bestScore) { bestScore = s; best = c }
            }
            if (best < 0) continue
            boxes += RawBox(at(0, i) * k, at(1, i) * k, at(2, i) * k, at(3, i) * k, best, bestScore)
        }
        return boxes
    }

    fun iou(a: RawBox, b: RawBox): Float {
        val ix = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val inter = ix * iy
        val union = a.w * a.h + b.w * b.h - inter
        return if (union <= 0f) 0f else inter / union
    }

    /** Class-aware greedy NMS. */
    fun nms(boxes: List<RawBox>, iouThreshold: Float, maxDetections: Int = 100): List<RawBox> {
        val sorted = boxes.sortedByDescending { it.score }
        val keep = ArrayList<RawBox>()
        val removed = BooleanArray(sorted.size)
        for (i in sorted.indices) {
            if (removed[i]) continue
            val a = sorted[i]
            keep += a
            if (keep.size >= maxDetections) break
            for (j in i + 1 until sorted.size) {
                if (!removed[j] && sorted[j].cls == a.cls && iou(a, sorted[j]) > iouThreshold) removed[j] = true
            }
        }
        return keep
    }

    /**
     * Splits a detector label into card id and team. Training labels may carry the team
     * ("hog_rider_enemy" / "hog_rider_ally"); without a suffix the team is null and has to be
     * decided from the health-bar colour or position.
     */
    fun splitLabel(label: String): Pair<String, Team?> = when {
        label.endsWith("_enemy") -> label.removeSuffix("_enemy") to Team.ENEMY
        label.endsWith("_ally") -> label.removeSuffix("_ally") to Team.ALLY
        else -> label to null
    }

    /** Team from counts of red vs blue pixels in the strip above a box; null if neither dominates. */
    fun teamFromBarColor(redPixels: Int, bluePixels: Int, minPixels: Int = 6): Team? = when {
        redPixels >= minPixels && redPixels > bluePixels * 2 -> Team.ENEMY
        bluePixels >= minPixels && bluePixels > redPixels * 2 -> Team.ALLY
        else -> null
    }
}
