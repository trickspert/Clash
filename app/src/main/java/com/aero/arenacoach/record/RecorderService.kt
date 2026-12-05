package com.aero.arenacoach.record

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import com.aero.arenacoach.MainActivity
import com.aero.arenacoach.R
import com.aero.arenacoach.data.Match
import com.aero.arenacoach.data.MatchStore
import com.aero.arenacoach.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface RecState {
    data object Idle : RecState
    data class Recording(val matchId: String, val startedElapsedMs: Long, val marks: Int) : RecState
    data class Finished(val matchId: String) : RecState
    data class Failed(val message: String) : RecState
}

/**
 * Records the screen (video only) with MediaProjection + MediaRecorder while you play.
 * Nothing touches the game: it only watches. Analysis happens after the match.
 */
class RecorderService : Service() {

    companion object {
        private const val TAG = "RecorderService"
        const val ACTION_START = "com.aero.arenacoach.START"
        const val ACTION_STOP = "com.aero.arenacoach.STOP"
        const val ACTION_MARK = "com.aero.arenacoach.MARK"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        private const val CHANNEL_ID = "recording"
        private const val NOTIF_ID = 42

        private val _state = MutableStateFlow<RecState>(RecState.Idle)
        val state: StateFlow<RecState> = _state

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, RecorderService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            ctx.startForegroundService(i)
        }

        fun command(ctx: Context, action: String) {
            ctx.startService(Intent(ctx, RecorderService::class.java).setAction(action))
        }

        fun clearFinished() {
            if (_state.value !is RecState.Recording) _state.value = RecState.Idle
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var matchId: String? = null
    private var startedAt = 0L
    private val marks = ArrayList<Double>()
    private var stopping = false

    private val projectionCallback = object : MediaProjection.Callback() {
        // The system or the user ended the capture (e.g. from the status bar chip).
        override fun onStop() {
            handler.post { if (recorder != null) stopRecording() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_MARK -> handleMark()
            ACTION_STOP -> stopRecording()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        if (recorder != null) return
        // Must be in the foreground with type mediaProjection BEFORE getMediaProjection (Android 14+).
        startForeground(NOTIF_ID, buildNotification(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) {
            fail("Screen capture permission was not granted.")
            return
        }

        val store = MatchStore(this)
        val id = store.newId()
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val proj = mpm.getMediaProjection(resultCode, data) ?: error("MediaProjection unavailable")
            proj.registerCallback(projectionCallback, handler)
            projection = proj

            val (w, h, dpi) = screenSize()
            val size = RecordMath.fitRecordSize(w, h)
            store.dir(id).mkdirs()
            val out = store.videoFile(id)

            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            rec.setVideoSize(size.width, size.height)
            rec.setVideoFrameRate(30)
            rec.setVideoEncodingBitRate(4_000_000)
            rec.setOutputFile(out.absolutePath)
            rec.prepare()
            recorder = rec

            display = proj.createVirtualDisplay(
                "arena-coach", size.width, size.height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.surface, null, handler,
            )
            rec.start()

            matchId = id
            startedAt = SystemClock.elapsedRealtime()
            marks.clear()
            store.save(Match(id, System.currentTimeMillis(), 0.0, emptyList(), Prefs(this).deck, ""))
            _state.value = RecState.Recording(id, startedAt, 0)
            Log.i(TAG, "recording ${size.width}x${size.height} -> $out")
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            releaseAll()
            store.delete(id)
            fail("Could not start recording: ${t.message}")
        }
    }

    private fun handleMark() {
        val id = matchId ?: return
        val t = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
        marks += t
        _state.value = RecState.Recording(id, startedAt, marks.size)
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(marks.size))
    }

    private fun stopRecording() {
        if (stopping) return
        stopping = true
        val id = matchId
        val duration = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
        var ok = true
        try {
            recorder?.stop()
        } catch (t: RuntimeException) {
            // stop() throws if no frame was ever encoded; the file is unusable then.
            Log.w(TAG, "recorder.stop failed", t)
            ok = false
        }
        releaseAll()

        val store = MatchStore(this)
        if (id != null) {
            if (ok && store.videoFile(id).length() > 0) {
                val prev = store.load(id)
                store.save(
                    Match(id, prev?.createdAtMs ?: System.currentTimeMillis(), duration, marks.toList(),
                        prev?.deck ?: Prefs(this).deck, prev?.notes ?: "")
                )
                _state.value = RecState.Finished(id)
            } else {
                store.delete(id)
                _state.value = RecState.Failed("The recording was empty. Try again and keep it running for a few seconds.")
            }
        } else if (_state.value is RecState.Recording) {
            _state.value = RecState.Idle
        }
        matchId = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Shared rollback path for failed start and normal stop. Order: display -> recorder -> projection. */
    private fun releaseAll() {
        runCatching { display?.release() }
        display = null
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        projection?.let { p ->
            runCatching { p.unregisterCallback(projectionCallback) }
            runCatching { p.stop() }
        }
        projection = null
    }

    private fun fail(msg: String) {
        _state.value = RecState.Failed(msg)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null) stopRecording()
        super.onDestroy()
    }

    private fun screenSize(): Triple<Int, Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val dpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Triple(b.width(), b.height(), dpi)
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels, dm.heightPixels, dpi)
        }
    }

    private fun buildNotification(markCount: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Match recording", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        fun svc(action: String, req: Int) = PendingIntent.getService(
            this, req, Intent(this, RecorderService::class.java).setAction(action), flags
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val text = if (markCount == 0) "Tap \"Mark\" right after a bad trade so the coach looks closer."
        else "$markCount moment(s) marked."
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle("Recording match")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Mark mistake", svc(ACTION_MARK, 1)).build())
            .addAction(Notification.Action.Builder(null, "Stop", svc(ACTION_STOP, 2)).build())
            .build()
    }
}
