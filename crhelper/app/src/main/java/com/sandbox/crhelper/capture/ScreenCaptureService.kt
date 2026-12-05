package com.sandbox.crhelper.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.sandbox.crhelper.LiveEngine
import com.sandbox.crhelper.MainActivity
import com.sandbox.crhelper.R
import com.sandbox.crhelper.RunState
import com.sandbox.crhelper.overlay.OverlayService
import com.sandbox.crhelper.ui.Prefs
import com.sandbox.crhelper.vision.VisionPipeline
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service (type mediaProjection) that mirrors the screen into an ImageReader,
 * throttles to the configured FPS, and runs vision + decision on a single analysis thread.
 * Frames arriving while the analyzer is busy are dropped (latest-frame-wins), so latency
 * never queues up.
 */
class ScreenCaptureService : Service() {

    companion object {
        private const val TAG = "ScreenCapture"
        const val ACTION_START = "com.sandbox.crhelper.capture.START"
        const val ACTION_STOP = "com.sandbox.crhelper.capture.STOP"
        const val ACTION_DUMP = "com.sandbox.crhelper.capture.DUMP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val CHANNEL = "capture"
        private const val NOTIF_ID = 17
        /** Longest captured edge; frames are downscaled for speed. */
        private const val MAX_CAPTURE_WIDTH = 720

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            ctx.startForegroundService(
                Intent(ctx, ScreenCaptureService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data)
            )
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ScreenCaptureService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var captureThread: HandlerThread
    private lateinit var captureHandler: Handler
    private val analysis = Executors.newSingleThreadExecutor { r -> Thread(r, "crhelper-analysis") }
    private val busy = AtomicBoolean(false)

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var pipeline: VisionPipeline? = null
    private var width = 0
    private var height = 0
    private var dpi = 0
    private var minFrameIntervalMs = 50L
    private var lastAcceptedMs = 0L
    private var stopped = false

    // Reused frame bitmaps (analysis thread owns `frame` while busy is set).
    private var padded: Bitmap? = null
    private var frame: Bitmap? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "projection stopped by the system or user")
            captureHandler.post { shutdown() }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            // Android 14+: e.g. single-app capture of a window with another size, or rotation.
            captureHandler.post { resize(width, height) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        captureThread = HandlerThread("crhelper-capture").also { it.start() }
        captureHandler = Handler(captureThread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_DUMP -> LiveEngine.dumpRequested.set(true)
            ACTION_STOP -> shutdown()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        if (projection != null) return
        // Android 14+: must already be in the foreground with type mediaProjection before getMediaProjection().
        startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) return fail("Screen capture was not allowed.")

        try {
            val prefs = Prefs(this)
            minFrameIntervalMs = 1000L / prefs.fps
            val deck = LiveEngine.startMatch(this)
            pipeline = VisionPipeline(this, LiveEngine.layout(this), LiveEngine.db(this))
            Log.i(TAG, "deck=${deck.id} detector=${pipeline?.detectorAvailable} fps=${prefs.fps}")

            val mpm = getSystemService(MediaProjectionManager::class.java)
            val proj = mpm.getMediaProjection(code, data) ?: return fail("MediaProjection unavailable.")
            proj.registerCallback(projectionCallback, captureHandler) // before createVirtualDisplay (Android 14+)
            projection = proj

            val (sw, sh) = ScreenSize.real(this)
            dpi = resources.displayMetrics.densityDpi
            val (w, h) = scaled(sw, sh)
            width = w; height = h
            val r = newReader(w, h)
            reader = r
            display = proj.createVirtualDisplay(
                "crhelper", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, captureHandler,
            )
            LiveEngine.runState.value = RunState.CAPTURE
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SHOW))
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            fail("Could not start capture: ${t.message}")
        }
    }

    private fun scaled(w: Int, h: Int): Pair<Int, Int> {
        if (w <= MAX_CAPTURE_WIDTH) return w to h
        val s = MAX_CAPTURE_WIDTH.toFloat() / w
        return MAX_CAPTURE_WIDTH to ((h * s).toInt() and 1.inv())
    }

    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).also {
            it.setOnImageAvailableListener({ rd -> onImage(rd) }, captureHandler)
        }

    private fun resize(w0: Int, h0: Int) {
        val d = display ?: return
        val (w, h) = scaled(w0, h0)
        if (w == width && h == height) return
        val old = reader
        val r = newReader(w, h)
        d.resize(w, h, dpi)
        d.surface = r.surface
        reader = r
        width = w; height = h
        old?.close()
    }

    private fun onImage(rd: ImageReader) {
        val img = try { rd.acquireLatestImage() } catch (e: IllegalStateException) { null } ?: return
        try {
            val now = SystemClock.uptimeMillis()
            if (now - lastAcceptedMs < minFrameIntervalMs || busy.get()) return
            lastAcceptedMs = now
            val bmp = copyToBitmap(img)
            busy.set(true)
            analysis.execute { analyze(bmp, now) }
        } finally {
            img.close()
        }
    }

    /** RGBA_8888 Image → Bitmap, honouring row padding. Reuses buffers. */
    private fun copyToBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val w = img.width
        val h = img.height
        val paddedW = rowStride / pixelStride
        val p = padded?.takeIf { it.width == paddedW && it.height == h }
            ?: Bitmap.createBitmap(paddedW, h, Bitmap.Config.ARGB_8888).also { padded?.recycle(); padded = it }
        plane.buffer.rewind()
        p.copyPixelsFromBuffer(plane.buffer)
        if (paddedW == w) return p
        val f = frame?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frame?.recycle(); frame = it }
        Canvas(f).drawBitmap(p, 0f, 0f, null)
        return f
    }

    private fun analyze(bmp: Bitmap, tsMs: Long) {
        try {
            val pl = pipeline ?: return
            val deck = LiveEngine.currentDeck() ?: return
            if (LiveEngine.dumpRequested.getAndSet(false)) dump(bmp)
            val state = pl.process(bmp, tsMs, deck, LiveEngine.overlayMasks)
            LiveEngine.onFrame(state)
        } catch (t: Throwable) {
            Log.e(TAG, "analysis failed", t)
            LiveEngine.lastError.value = t.message
        } finally {
            busy.set(false)
        }
    }

    /** Saves a frame for ROI calibration and card-template cropping (Android/data/<pkg>/files/dumps). */
    private fun dump(bmp: Bitmap) {
        val dir = File(getExternalFilesDir(null), "dumps").apply { mkdirs() }
        val f = File(dir, "frame_${System.currentTimeMillis()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i(TAG, "dumped ${f.absolutePath}")
    }

    private fun fail(msg: String) {
        LiveEngine.lastError.value = msg
        shutdown()
    }

    private fun shutdown() {
        if (stopped) return
        stopped = true
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.let { it.unregisterCallback(projectionCallback); it.stop() }
        projection = null
        analysis.execute {
            pipeline?.close(); pipeline = null
        }
        LiveEngine.stopMatch()
        startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        analysis.shutdown()
        captureThread.quitSafely()
        padded?.recycle(); frame?.recycle()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_capture), NotificationManager.IMPORTANCE_LOW))
        fun service(cls: Class<*>, action: String, req: Int) = PendingIntent.getService(
            this, req, Intent(this, cls).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.notif_capture_title))
            .setContentText(getString(R.string.notif_capture_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.action_toggle), service(OverlayService::class.java, OverlayService.ACTION_TOGGLE, 1)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.action_dump), service(ScreenCaptureService::class.java, ACTION_DUMP, 2)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.action_stop), service(ScreenCaptureService::class.java, ACTION_STOP, 3)).build())
            .build()
    }
}
