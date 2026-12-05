package com.sandbox.crhelper.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.sandbox.crhelper.LiveEngine
import com.sandbox.crhelper.MainActivity
import com.sandbox.crhelper.R
import com.sandbox.crhelper.RunState
import com.sandbox.crhelper.capture.ScreenCaptureService
import com.sandbox.crhelper.capture.SyntheticStateInjector
import com.sandbox.crhelper.ui.Prefs
import com.sandbox.crhelper.vision.RectN
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Two overlay windows (TYPE_APPLICATION_OVERLAY, needs SYSTEM_ALERT_WINDOW):
 *
 *  - Guide layer: full screen, FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
 *    FLAG_LAYOUT_NO_LIMITS. Every touch goes through to the game. On Android 12+ the system only
 *    passes touches through an untrusted overlay whose alpha ≤ 0.8, so alpha is capped there.
 *  - Panel: small, touchable (drag/resize/buttons), FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
 *    FLAG_LAYOUT_NO_LIMITS, so touches outside it still reach the game.
 *
 * Also runs the synthetic simulator (ACTION_SYNTHETIC) when no capture is wanted.
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "OverlayService"
        const val ACTION_SHOW = "com.sandbox.crhelper.overlay.SHOW"
        const val ACTION_SYNTHETIC = "com.sandbox.crhelper.overlay.SYNTHETIC"
        const val ACTION_TOGGLE = "com.sandbox.crhelper.overlay.TOGGLE"
        const val ACTION_STOP = "com.sandbox.crhelper.overlay.STOP"
        private const val CHANNEL = "overlay"
        private const val NOTIF_ID = 18
        private const val MAX_PASSTHROUGH_ALPHA = 0.8f
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private var guide: GuideView? = null
    private var panel: PanelView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var simJob: Job? = null
    private var guideHiddenByUser = false // panel ◐ hides just the guide layer

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW -> ensureWindows()
            ACTION_SYNTHETIC -> { ensureWindows(); startSimulation() }
            ACTION_TOGGLE -> LiveEngine.overlayVisible.value = !LiveEngine.overlayVisible.value
            ACTION_STOP -> stopAll()
        }
        return START_NOT_STICKY
    }

    private fun ensureWindows() {
        if (guide != null) return
        if (!Settings.canDrawOverlays(this)) {
            LiveEngine.lastError.value = "Overlay permission missing"
            stopSelf(); return
        }
        val db = LiveEngine.db(this)
        val layout = LiveEngine.layout(this)
        val d = resources.displayMetrics.density

        val g = GuideView(this, db, layout).apply { showDebug = prefs.showDebug; showRois = prefs.showRois }
        val gp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = if (Build.VERSION.SDK_INT >= 31) minOf(prefs.opacity, MAX_PASSTHROUGH_ALPHA) else prefs.opacity
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(g, gp)
        guide = g

        val pp = WindowManager.LayoutParams(
            prefs.panelW.takeIf { it > 0 } ?: (280 * d).toInt(),
            prefs.panelH.takeIf { it > 0 } ?: (150 * d).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.panelX.takeIf { it >= 0 } ?: (8 * d).toInt()
            y = prefs.panelY.takeIf { it >= 0 } ?: (8 * d).toInt()
        }
        val minW = (180 * d).toInt(); val minH = (90 * d).toInt()
        val p = PanelView(
            this, db,
            onMove = { dx, dy, done ->
                pp.x += dx; pp.y += dy
                panel?.let { wm.updateViewLayout(it, pp) }
                if (done) { prefs.panelX = pp.x; prefs.panelY = pp.y; publishMasks() }
            },
            onResize = { dw, dh, done ->
                pp.width = (pp.width + dw).coerceAtLeast(minW)
                pp.height = (pp.height + dh).coerceAtLeast(minH)
                panel?.let { wm.updateViewLayout(it, pp) }
                if (done) { prefs.panelW = pp.width; prefs.panelH = pp.height; publishMasks() }
            },
            onToggleGuide = {
                guideHiddenByUser = !guideHiddenByUser
                guide?.visibility = if (LiveEngine.overlayVisible.value && !guideHiddenByUser) View.VISIBLE else View.GONE
            },
            onClose = { stopAll() },
        )
        wm.addView(p, pp)
        panel = p
        panelParams = pp
        publishMasks()

        scope.launch {
            combine(LiveEngine.output, LiveEngine.overlayVisible) { o, v -> o to v }.collect { (o, visible) ->
                guide?.visibility = if (visible && !guideHiddenByUser) View.VISIBLE else View.GONE
                panel?.visibility = if (visible) View.VISIBLE else View.GONE
                guide?.update(o)
                panel?.update(o, guide?.visibility == View.VISIBLE)
            }
        }
    }

    /** Tell vision where our panel is, so detections under it are ignored. */
    private fun publishMasks() {
        val pp = panelParams ?: return
        val (sw, sh) = com.sandbox.crhelper.capture.ScreenSize.real(this)
        val w = sw.toFloat(); val h = sh.toFloat()
        LiveEngine.overlayMasks = listOf(
            RectN(
                (pp.x / w).coerceIn(0f, 1f), (pp.y / h).coerceIn(0f, 1f),
                ((pp.x + pp.width) / w).coerceIn(0f, 1f), ((pp.y + pp.height) / h).coerceIn(0f, 1f),
            )
        )
    }

    private fun startSimulation() {
        if (simJob != null) return
        val deck = LiveEngine.startMatch(this)
        val sim = SyntheticStateInjector(LiveEngine.db(this), deck, seed = (System.nanoTime() % 10_000).toInt(), autoPlay = prefs.simAutoPlay)
        LiveEngine.runState.value = RunState.SYNTHETIC
        postSimNotification()
        val frameMs = 1000L / prefs.fps
        simJob = scope.launch {
            while (isActive) {
                withContext(Dispatchers.Default) {
                    val frame = sim.step(frameMs)
                    LiveEngine.onFrame(frame)?.let { sim.apply(it.placement) }
                }
                delay(frameMs)
            }
        }
        Log.i(TAG, "synthetic match started, deck=${deck.id}")
    }

    private fun postSimNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_overlay), NotificationManager.IMPORTANCE_LOW))
        fun action(a: String, req: Int) = PendingIntent.getService(
            this, req, Intent(this, OverlayService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.notif_sim_title))
            .setContentText(getString(R.string.notif_sim_text))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.action_toggle), action(ACTION_TOGGLE, 11)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.action_stop), action(ACTION_STOP, 12)).build())
            .build()
        nm.notify(NOTIF_ID, n)
    }

    private fun stopAll() {
        simJob?.cancel(); simJob = null
        if (LiveEngine.runState.value == RunState.CAPTURE) ScreenCaptureService.stop(this)
        LiveEngine.stopMatch()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        guide?.let { wm.removeView(it) }; guide = null
        panel?.let { wm.removeView(it) }; panel = null
        LiveEngine.overlayMasks = emptyList()
        getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        super.onDestroy()
    }
}
