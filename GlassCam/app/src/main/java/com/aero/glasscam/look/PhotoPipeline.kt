package com.aero.glasscam.look

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Everything needed to turn a captured frame into the saved photo. */
data class PhotoRequest(
    val rotationDegrees: Int,
    val mirror: Boolean,
    /** Crop aspect as (w, h) in landscape terms, e.g. 4:3 or 1:1; null keeps the capture aspect. */
    val crop: Pair<Int, Int>?,
    val lut: Lut3D?,
    val lutMix: Float,
    val digicam: DigicamStyle?,
    val dateStamp: Boolean,
)

data class SavedPhoto(val uri: Uri, val thumbnail: Bitmap)

/**
 * Still pipeline: orient, crop, (digicam) downscale to the era's sensor size with lens smear,
 * LUT + look on all cores in horizontal bands, date stamp, JPEG (twice for the phone cam), MediaStore.
 */
object PhotoPipeline {

    private const val BAND = 256

    suspend fun process(context: Context, source: Bitmap, req: PhotoRequest): SavedPhoto =
        withContext(Dispatchers.Default) {
            var bmp = orient(source, req.rotationDegrees, req.mirror)
            if (bmp !== source) source.recycle()

            val style = req.digicam
            val crop = when {
                style != null -> 4 to 3
                else -> req.crop
            }
            if (crop != null) {
                val portrait = bmp.height > bmp.width
                val (aw, ah) = if (portrait) crop.second to crop.first else crop
                val r = ImageMath.centerCrop(bmp.width, bmp.height, aw, ah)
                if (r[2] != bmp.width || r[3] != bmp.height) {
                    val c = Bitmap.createBitmap(bmp, r[0], r[1], r[2], r[3])
                    if (c !== bmp) bmp.recycle()
                    bmp = c
                }
            }

            val look: LookParams
            val lut: Lut3D?
            val mix: Float
            if (style != null) {
                bmp = toSensor(bmp, style)
                look = style.look
                lut = null
                mix = 0f
            } else {
                look = LookParams.NEUTRAL
                lut = req.lut
                mix = req.lutMix
            }

            if (!bmp.isMutable || bmp.config != Bitmap.Config.ARGB_8888) {
                val m = bmp.copy(Bitmap.Config.ARGB_8888, true)
                bmp.recycle()
                bmp = m
            }
            if (lut != null && mix > 0f || look != LookParams.NEUTRAL) grade(bmp, lut, mix, look)

            if (style != null && req.dateStamp) {
                DateStamp.drawCorner(Canvas(bmp), bmp.width, bmp.height, style.stampColor.toInt())
            }

            val quality = style?.jpegQuality ?: 95
            var jpeg = encode(bmp, quality)
            if (style?.doubleJpeg == true) {
                // Second generation: the blocky, ringing look of a 2004 phone's encoder.
                val once = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                jpeg = encode(once, (quality + 8).coerceAtMost(100))
                once.recycle()
            }

            val thumb = thumbnail(bmp)
            bmp.recycle()
            val uri = saveJpeg(context, jpeg, if (style != null) "DIGI" else "IMG")
            SavedPhoto(uri, thumb)
        }

    private fun orient(src: Bitmap, rotation: Int, mirror: Boolean): Bitmap {
        if (rotation % 360 == 0 && !mirror) return src
        val m = Matrix()
        m.postRotate(rotation.toFloat())
        if (mirror) m.postScale(-1f, 1f)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /** Downscale to the style's sensor size; softer styles go lower first and come back up. */
    private fun toSensor(src: Bitmap, style: DigicamStyle): Bitmap {
        val (tw, th) = ImageMath.digicamSize(src.width, src.height, style)
        var cur = src
        // Halve in steps so the downscale averages instead of skipping pixels.
        while (cur.width / 2 >= tw * 2 && cur.height / 2 >= th * 2) {
            val half = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
            if (cur !== src) cur.recycle()
            cur = half
        }
        val soft = 1f + style.look.softness * 1.2f
        val sw = (tw / soft).roundToInt().coerceAtLeast(16)
        val sh = (th / soft).roundToInt().coerceAtLeast(12)
        val small = Bitmap.createScaledBitmap(cur, sw, sh, true)
        if (cur !== src && cur !== small) cur.recycle()
        val out = if (sw == tw && sh == th) small else Bitmap.createScaledBitmap(small, tw, th, true)
        if (out !== small) small.recycle()
        if (src !== out && src !== small) src.recycle()
        return out
    }

    private suspend fun grade(bmp: Bitmap, lut: Lut3D?, mix: Float, look: LookParams) = coroutineScope {
        val w = bmp.width
        val h = bmp.height
        val seed = (System.nanoTime() and 0x7FFFFFFF).toInt()
        val bands = (h + BAND - 1) / BAND
        (0 until bands).map { b ->
            async(Dispatchers.Default) {
                val y0 = b * BAND
                val bh = minOf(BAND, h - y0)
                val src = IntArray(w * bh)
                val dst = IntArray(w * bh)
                bmp.getPixels(src, 0, w, 0, y0, w, bh)
                ImageMath.process(src, dst, w, bh, lut, mix, look, seed, yOffset = y0, fullHeight = h)
                bmp.setPixels(dst, 0, w, 0, y0, w, bh)
            }
        }.awaitAll()
    }

    private fun encode(bmp: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(bmp.width * bmp.height / 4)
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private fun thumbnail(bmp: Bitmap): Bitmap {
        val s = 192f / maxOf(bmp.width, bmp.height)
        return Bitmap.createScaledBitmap(bmp, (bmp.width * s).roundToInt().coerceAtLeast(1), (bmp.height * s).roundToInt().coerceAtLeast(1), true)
    }

    fun newName(prefix: String): String =
        "${prefix}_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    fun photoValues(name: String, pending: Boolean): ContentValues = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GlassCam")
        if (pending) put(MediaStore.Images.Media.IS_PENDING, 1)
    }

    private fun saveJpeg(context: Context, bytes: ByteArray, prefix: String): Uri {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, photoValues(newName(prefix), true))
            ?: error("MediaStore refused the new photo")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("cannot open $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        return uri
    }
}
