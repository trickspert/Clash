package com.aero.arenacoach.analysis

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.aero.arenacoach.record.RecordMath
import java.io.File
import kotlin.math.max

data class ExtractedFrame(val index: Int, val timeSec: Double, val nearMark: Boolean, val file: File)

/** Pulls planned frames out of the MP4 as downscaled JPEGs (long side <= [maxLongSide]). */
object FrameExtractor {

    fun durationSec(video: File): Double {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(video.absolutePath)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
        } finally {
            r.release()
        }
    }

    fun extract(
        video: File,
        outDir: File,
        plan: List<RecordMath.SamplePoint>,
        maxLongSide: Int = 1280,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<ExtractedFrame> {
        outDir.deleteRecursively()
        outDir.mkdirs()
        val r = MediaMetadataRetriever()
        val out = ArrayList<ExtractedFrame>()
        try {
            r.setDataSource(video.absolutePath)
            val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 720
            val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1280
            val scale = minOf(1.0, maxLongSide.toDouble() / max(vw, vh))
            val tw = (vw * scale).toInt().coerceAtLeast(1)
            val th = (vh * scale).toInt().coerceAtLeast(1)

            plan.forEachIndexed { i, p ->
                val us = (p.timeSec * 1_000_000).toLong()
                val bmp: Bitmap? = r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, tw, th)
                if (bmp != null) {
                    val idx = out.size
                    val f = File(outDir, "f%03d.jpg".format(idx))
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                    bmp.recycle()
                    out += ExtractedFrame(idx, p.timeSec, p.nearMark, f)
                }
                onProgress(i + 1, plan.size)
            }
        } finally {
            r.release()
        }
        return out
    }
}
