package com.sandbox.crhelper.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/** A detection in frame pixels. */
data class PixelBox(val label: String, val score: Float, val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * YOLOv8-nano TFLite detector. Expects `assets/models/yolov8n_cr.tflite` (a model YOU train on
 * labelled arena frames and export with `yolo export format=tflite`) and `assets/models/labels.txt`
 * (one class per line, in training order). Neither is bundled: [create] returns null without them
 * and the pipeline runs without unit detection.
 */
class YoloDetector private constructor(
    private val interpreter: Interpreter,
    private val labels: List<String>,
) : AutoCloseable {

    companion object {
        private const val TAG = "YoloDetector"
        const val MODEL = "models/yolov8n_cr.tflite"
        const val LABELS = "models/labels.txt"

        fun create(context: Context, threads: Int = 4): YoloDetector? = try {
            val labels = context.assets.open(LABELS).bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
            val model = mapAsset(context, MODEL)
            val itp = Interpreter(model, Interpreter.Options().setNumThreads(threads))
            YoloDetector(itp, labels).also { Log.i(TAG, "loaded: ${labels.size} classes, input ${it.inputSize}") }
        } catch (e: java.io.IOException) {
            Log.w(TAG, "detector unavailable (${e.message}); add $MODEL and $LABELS to enable unit detection")
            null
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "detector rejected: ${e.message}")
            null
        }

        private fun mapAsset(context: Context, name: String): MappedByteBuffer =
            context.assets.openFd(name).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { ch ->
                    ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
    }

    private val inTensor = interpreter.getInputTensor(0)
    private val outTensor = interpreter.getOutputTensor(0)
    val inputSize: Int = inTensor.shape()[1]
    private val outShape: IntArray = outTensor.shape()
    private val numClasses: Int

    init {
        val s = inTensor.shape()
        require(s.size == 4 && s[1] == s[2] && s[3] == 3) { "Expected NHWC square RGB input, got ${s.contentToString()}" }
        numClasses = (if (outShape[1] < outShape[2]) outShape[1] else outShape[2]) - 4
        require(numClasses == labels.size) { "Model has $numClasses classes, labels.txt has ${labels.size}" }
    }

    private val inputBitmap = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(inputBitmap)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(inputSize * inputSize)
    private val inBuf: ByteBuffer = ByteBuffer.allocateDirect(
        inputSize * inputSize * 3 * (if (inTensor.dataType() == DataType.FLOAT32) 4 else 1)
    ).order(ByteOrder.nativeOrder())
    private val outCount = outShape.fold(1) { a, b -> a * b }
    private val outBuf: ByteBuffer = ByteBuffer.allocateDirect(
        outCount * (if (outTensor.dataType() == DataType.FLOAT32) 4 else 1)
    ).order(ByteOrder.nativeOrder())
    private val outFloats = FloatArray(outCount)

    /** Runs the model on [crop] of [frame]; returns boxes in frame pixels. */
    fun detect(frame: Bitmap, crop: Rect, scoreThreshold: Float = 0.35f, iouThreshold: Float = 0.5f): List<PixelBox> {
        val lb = Letterbox.fit(crop.width(), crop.height(), inputSize)
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(frame, crop, RectF(lb.padX, lb.padY, lb.padX + crop.width() * lb.scale, lb.padY + crop.height() * lb.scale), paint)
        inputBitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        fillInput()

        outBuf.rewind()
        interpreter.run(inBuf, outBuf)
        readOutput()

        val raw = YoloDecoder.decode(outFloats, outShape, numClasses, inputSize, scoreThreshold)
        return YoloDecoder.nms(raw, iouThreshold).map { b ->
            PixelBox(
                labels[b.cls], b.score,
                crop.left + lb.unmapX(b.left), crop.top + lb.unmapY(b.top),
                crop.left + lb.unmapX(b.right), crop.top + lb.unmapY(b.bottom),
            )
        }
    }

    private fun fillInput() {
        inBuf.rewind()
        when (inTensor.dataType()) {
            DataType.FLOAT32 -> for (p in pixels) {
                inBuf.putFloat(((p shr 16) and 0xFF) / 255f)
                inBuf.putFloat(((p shr 8) and 0xFF) / 255f)
                inBuf.putFloat((p and 0xFF) / 255f)
            }
            DataType.UINT8 -> for (p in pixels) {
                inBuf.put(((p shr 16) and 0xFF).toByte()); inBuf.put(((p shr 8) and 0xFF).toByte()); inBuf.put((p and 0xFF).toByte())
            }
            DataType.INT8 -> {
                val q = inTensor.quantizationParams()
                for (p in pixels) for (shift in intArrayOf(16, 8, 0)) {
                    val v = ((p shr shift) and 0xFF) / 255f
                    inBuf.put((v / q.scale + q.zeroPoint).toInt().coerceIn(-128, 127).toByte())
                }
            }
            else -> throw IllegalStateException("Unsupported input type ${inTensor.dataType()}")
        }
        inBuf.rewind()
    }

    private fun readOutput() {
        outBuf.rewind()
        when (outTensor.dataType()) {
            DataType.FLOAT32 -> outBuf.asFloatBuffer().get(outFloats)
            DataType.UINT8, DataType.INT8 -> {
                val q = outTensor.quantizationParams()
                val signed = outTensor.dataType() == DataType.INT8
                for (i in 0 until outCount) {
                    val b = outBuf.get(i).toInt()
                    val v = if (signed) b else b and 0xFF
                    outFloats[i] = (v - q.zeroPoint) * q.scale
                }
            }
            else -> throw IllegalStateException("Unsupported output type ${outTensor.dataType()}")
        }
    }

    override fun close() {
        interpreter.close()
        inputBitmap.recycle()
    }
}
