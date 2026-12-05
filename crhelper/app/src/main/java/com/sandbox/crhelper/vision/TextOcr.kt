package com.sandbox.crhelper.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

data class OcrLine(val text: String, val box: Rect)

/** ML Kit on-device Latin text recognition (bundled model, no download). Blocking; call off the main thread. */
class TextOcr : AutoCloseable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    fun recognize(bitmap: Bitmap, timeoutMs: Long = 400): List<OcrLine> {
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), timeoutMs, TimeUnit.MILLISECONDS)
        return result.textBlocks.flatMap { b -> b.lines.mapNotNull { l -> l.boundingBox?.let { OcrLine(l.text, it) } } }
    }

    override fun close() = recognizer.close()
}
