package com.sandbox.crhelper

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.sandbox.crhelper.capture.ScreenCaptureService
import com.sandbox.crhelper.overlay.OverlayService
import com.sandbox.crhelper.ui.SettingsScreen

/**
 * Settings + start/stop. Start flow:
 *  1. overlay permission (system settings page), 2. notification permission (Android 13+),
 *  3. MediaProjection consent, 4. foreground capture service, which then shows the overlay.
 * Synthetic mode skips 3–4 and runs the simulator inside the overlay service.
 */
class MainActivity : ComponentActivity() {

    private val captureConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            ScreenCaptureService.start(this, res.resultCode, data)
            moveTaskToBack(true) // get out of the way; switch to the game
        } else {
            Toast.makeText(this, R.string.capture_denied, Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        val db = LiveEngine.db(this)
        setContent {
            SettingsScreen(
                decks = db.decks,
                canDrawOverlays = { Settings.canDrawOverlays(this) },
                onRequestOverlay = ::requestOverlayPermission,
                onStartCapture = ::startCapture,
                onStartSynthetic = ::startSynthetic,
                onStop = ::stopAll,
            )
        }
    }

    private fun requestOverlayPermission() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    private fun startCapture() {
        if (!Settings.canDrawOverlays(this)) return requestOverlayPermission()
        if (LiveEngine.runState.value != RunState.IDLE) stopAll()
        val mpm = getSystemService(MediaProjectionManager::class.java)
        captureConsent.launch(mpm.createScreenCaptureIntent())
    }

    private fun startSynthetic() {
        if (!Settings.canDrawOverlays(this)) return requestOverlayPermission()
        if (LiveEngine.runState.value != RunState.IDLE) stopAll()
        startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SYNTHETIC))
    }

    private fun stopAll() {
        when (LiveEngine.runState.value) {
            RunState.CAPTURE -> ScreenCaptureService.stop(this)
            RunState.SYNTHETIC -> startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
            RunState.IDLE -> Unit
        }
    }
}
