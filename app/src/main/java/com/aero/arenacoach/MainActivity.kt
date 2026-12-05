package com.aero.arenacoach

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.aero.arenacoach.record.RecorderService
import com.aero.arenacoach.ui.App
import com.aero.arenacoach.ui.MainViewModel

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            RecorderService.start(this, res.resultCode, data)
            // Get out of the way so the player can switch to the game.
            moveTaskToBack(true)
        }
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            App(
                vm = vm,
                onStartRecording = {
                    val mpm = getSystemService(MediaProjectionManager::class.java)
                    captureLauncher.launch(mpm.createScreenCaptureIntent())
                },
                onMark = { RecorderService.command(this, RecorderService.ACTION_MARK) },
                onStop = { RecorderService.command(this, RecorderService.ACTION_STOP) },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refresh()
    }
}
