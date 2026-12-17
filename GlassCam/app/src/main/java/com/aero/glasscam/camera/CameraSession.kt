package com.aero.glasscam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaActionSound
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.aero.glasscam.data.AspectMode
import com.aero.glasscam.data.CaptureMode
import com.aero.glasscam.data.FlashMode
import com.aero.glasscam.data.LutEntry
import com.aero.glasscam.data.LutLibrary
import com.aero.glasscam.data.Settings
import com.aero.glasscam.data.TimerMode
import com.aero.glasscam.gl.LookProcessor
import com.aero.glasscam.gl.RenderState
import com.aero.glasscam.look.DigicamStyle
import com.aero.glasscam.look.LookParams
import com.aero.glasscam.look.PhotoPipeline
import com.aero.glasscam.look.PhotoRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Owns CameraX and every piece of camera state the UI shows. Activity-scoped; all public methods
 * are called on the main thread. Fields are Compose state so the UI recomposes on change.
 */
class CameraSession(private val activity: ComponentActivity) {

    val settings = Settings(activity)
    private val lutLibrary = LutLibrary(activity)
    private val processor = LookProcessor()
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = ContextCompat.getMainExecutor(activity)
    private val sound = MediaActionSound().apply {
        load(MediaActionSound.SHUTTER_CLICK)
        load(MediaActionSound.START_VIDEO_RECORDING)
        load(MediaActionSound.STOP_VIDEO_RECORDING)
    }

    // ---------------------------------------------------------------- UI state
    var mode by mutableStateOf(settings.mode); private set
    var lensFacing by mutableIntStateOf(CameraSelector.LENS_FACING_BACK); private set
    var aspect by mutableStateOf(settings.aspect); private set
    var flash by mutableStateOf(settings.flash); private set
    var timer by mutableStateOf(settings.timer); private set
    var grid by mutableStateOf(settings.grid); private set
    var mirrorFront by mutableStateOf(settings.mirrorFront); private set
    var video4k by mutableStateOf(settings.video4k); private set

    var luts by mutableStateOf(lutLibrary.entries()); private set
    var lutId by mutableStateOf(settings.lutId); private set
    var lutMix by mutableFloatStateOf(settings.lutMix); private set

    var digicam by mutableStateOf(DigicamStyle.byName(settings.digicam)); private set
    var dateStamp by mutableStateOf(settings.stampFor(digicam.name, digicam.stampDefault)); private set
    var digicamMovie by mutableStateOf(false); private set

    /** The zoom the UI asked for; the camera follows it. */
    var zoom by mutableFloatStateOf(1f); private set
    var minZoom by mutableFloatStateOf(1f); private set
    var maxZoom by mutableFloatStateOf(1f); private set

    var exposureIndex by mutableIntStateOf(0); private set
    var exposureMin by mutableIntStateOf(0); private set
    var exposureMax by mutableIntStateOf(0); private set
    var exposureStep by mutableFloatStateOf(0f); private set

    var recording by mutableStateOf(false); private set
    var recordSeconds by mutableLongStateOf(0L); private set
    var countdown by mutableIntStateOf(0); private set
    /** Increments on every shutter press so the UI can blink. */
    var shutterTick by mutableIntStateOf(0); private set
    var busy by mutableIntStateOf(0); private set
    var thumbnail by mutableStateOf<Bitmap?>(null); private set
    var lastUri by mutableStateOf<Uri?>(null); private set
    private var lastIsVideo = false
    var message by mutableStateOf<String?>(null)
    /** Surface.ROTATION_* of how the phone is held (the UI stays portrait). */
    var deviceRotation by mutableIntStateOf(Surface.ROTATION_0); private set
    /** False when the GL effect failed on this device: preview runs without live grading. */
    var liveLookAvailable by mutableStateOf(true); private set

    val isVideo: Boolean get() = mode == CaptureMode.VIDEO || (mode == CaptureMode.DIGICAM && digicamMovie)
    val stops: List<Float> get() = ZoomMath.stops(minZoom, maxZoom)
    val currentLut: LutEntry? get() = lutId?.let { id -> luts.firstOrNull { it.id == id } }

    // ---------------------------------------------------------------- CameraX
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var previewView: PreviewView? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var boundKey: String? = null
    private var timerJob: Job? = null

    private val orientationListener = object : OrientationEventListener(activity) {
        override fun onOrientationChanged(deg: Int) {
            if (deg == ORIENTATION_UNKNOWN) return
            val rot = when (deg) {
                in 45 until 135 -> Surface.ROTATION_270
                in 135 until 225 -> Surface.ROTATION_180
                in 225 until 315 -> Surface.ROTATION_90
                else -> Surface.ROTATION_0
            }
            if (rot != deviceRotation) {
                deviceRotation = rot
                imageCapture?.targetRotation = rot
                if (activeRecording == null) videoCapture?.targetRotation = rot
            }
        }
    }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                if (orientationListener.canDetectOrientation()) orientationListener.enable()
            }
            override fun onPause(owner: LifecycleOwner) = orientationListener.disable()
            override fun onDestroy(owner: LifecycleOwner) = release()
        })
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            provider = try { future.get() } catch (t: Throwable) {
                message = "Camera unavailable: ${t.message}"; null
            }
            bind()
        }, main)
        pushLook()
        loadLastCapture()
    }

    fun attach(view: PreviewView) {
        previewView = view
        bind()
    }

    /** (Re)binds use cases when what is needed changed. Safe to call often. */
    private fun bind(force: Boolean = false) {
        val prov = provider ?: return
        val pv = previewView ?: return
        if (activeRecording != null) return
        val video = isVideo
        val digi = mode == CaptureMode.DIGICAM
        val key = listOf(lensFacing, video, aspect, digi, video4k, liveLookAvailable).joinToString("|")
        if (!force && key == boundKey) return
        boundKey = key

        val wide = aspect == AspectMode.R16_9 && !digi
        val ratio = if (wide) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3
        val ratioStrategy = if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratioStrategy).build())
            .build()
        preview.setSurfaceProvider(pv.surfaceProvider)

        val group = UseCaseGroup.Builder().addUseCase(preview)
        if (video) {
            val quality = when {
                digi -> Quality.SD
                video4k -> Quality.UHD
                else -> Quality.FHD
            }
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality)))
                .setAspectRatio(ratio)
                .build()
            val vc = VideoCapture.Builder(recorder)
                .setMirrorMode(if (mirrorFront) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF)
                .setTargetRotation(deviceRotation)
                .build()
            group.addUseCase(vc)
            videoCapture = vc
            imageCapture = null
            if (liveLookAvailable) {
                group.addEffect(processor.effect(CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE, ::onEffectError))
            }
        } else {
            val target = when {
                digi -> Size(2592, 1944) // enough for the biggest style; less to process
                wide -> Size(4000, 2250)
                else -> Size(4000, 3000)
            }
            val ic = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(ratioStrategy)
                        .setResolutionStrategy(ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build(),
                )
                .setFlashMode(flash.toImageCapture())
                .setTargetRotation(deviceRotation)
                .build()
            group.addUseCase(ic)
            imageCapture = ic
            videoCapture = null
            if (liveLookAvailable) group.addEffect(processor.effect(CameraEffect.PREVIEW, ::onEffectError))
        }

        val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        try {
            camera?.cameraInfo?.zoomState?.removeObservers(activity)
            prov.unbindAll()
            val cam = prov.bindToLifecycle(activity, selector, group.build())
            camera = cam
            cam.cameraInfo.zoomState.observe(activity) { zs ->
                minZoom = zs.minZoomRatio
                maxZoom = zs.maxZoomRatio
            }
            val zs = cam.cameraInfo.zoomState.value
            if (zs != null) { minZoom = zs.minZoomRatio; maxZoom = zs.maxZoomRatio }
            setZoomRatio(zoom.coerceIn(minZoom, maxZoom))
            val es = cam.cameraInfo.exposureState
            if (es.isExposureCompensationSupported) {
                exposureMin = es.exposureCompensationRange.lower
                exposureMax = es.exposureCompensationRange.upper
                exposureStep = es.exposureCompensationStep.toFloat()
            } else {
                exposureMin = 0; exposureMax = 0; exposureStep = 0f
            }
            exposureIndex = 0
            if (flash == FlashMode.ON && video) cam.cameraControl.enableTorch(false)
        } catch (t: Throwable) {
            Log.e(TAG, "bind failed", t)
            boundKey = null
            if (liveLookAvailable) {
                // Some stream combinations refuse the effect; fall back to an ungraded preview.
                liveLookAvailable = false
                bind(force = true)
            } else {
                message = "Camera failed to start: ${t.message}"
            }
        }
    }

    private fun onEffectError(t: Throwable) {
        Log.e(TAG, "effect error", t)
        main.execute {
            if (liveLookAvailable) {
                liveLookAvailable = false
                message = "Live look preview is off on this device. Photos are still graded."
                bind(force = true)
            }
        }
    }

    // ---------------------------------------------------------------- zoom / focus / exposure
    fun setZoomRatio(z: Float) {
        val c = z.coerceIn(minZoom, maxZoom.coerceAtLeast(minZoom))
        zoom = c
        camera?.cameraControl?.setZoomRatio(c)
    }

    /** Tap to focus and meter at view coordinates of the PreviewView. [lock] = AE/AF lock. */
    fun focusAt(x: Float, y: Float, lock: Boolean) {
        val pv = previewView ?: return
        val cam = camera ?: return
        val point = pv.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .apply { if (lock) disableAutoCancel() else setAutoCancelDuration(5, TimeUnit.SECONDS) }
            .build()
        cam.cameraControl.startFocusAndMetering(action)
        if (!lock) applyExposureIndex(0)
    }

    fun applyExposureIndex(i: Int) {
        if (exposureStep <= 0f) return
        val c = i.coerceIn(exposureMin, exposureMax)
        if (c == exposureIndex) return
        exposureIndex = c
        camera?.cameraControl?.setExposureCompensationIndex(c)
    }

    /** Exposure bias in EV for a 0-centred slider value. */
    fun setExposureEv(ev: Float) {
        if (exposureStep <= 0f) return
        applyExposureIndex((ev / exposureStep).roundToInt())
    }

    val exposureEv: Float get() = exposureIndex * exposureStep

    // ---------------------------------------------------------------- settings
    fun selectMode(m: CaptureMode) {
        if (recording || m == mode) return
        mode = m
        settings.mode = m
        pushLook()
        bind()
    }

    fun flipCamera() {
        if (recording) return
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT
        else CameraSelector.LENS_FACING_BACK
        zoom = 1f
        bind()
    }

    fun selectAspect(a: AspectMode) {
        if (recording) return
        aspect = a; settings.aspect = a; bind()
    }

    fun cycleFlash() {
        flash = FlashMode.entries[(flash.ordinal + 1) % FlashMode.entries.size]
        settings.flash = flash
        imageCapture?.flashMode = flash.toImageCapture()
        if (recording) camera?.cameraControl?.enableTorch(flash == FlashMode.ON)
    }

    fun selectFlash(f: FlashMode) {
        flash = f; settings.flash = f
        imageCapture?.flashMode = f.toImageCapture()
        if (recording) camera?.cameraControl?.enableTorch(f == FlashMode.ON)
    }

    fun selectTimer(t: TimerMode) { timer = t; settings.timer = t }
    fun toggleGrid() { grid = !grid; settings.grid = grid }
    fun toggleMirror() { mirrorFront = !mirrorFront; settings.mirrorFront = mirrorFront; bind(force = isVideo) }
    fun toggleVideo4k() { video4k = !video4k; settings.video4k = video4k; bind() }

    fun selectLut(id: String?) {
        lutId = id; settings.lutId = id
        pushLook()
    }

    fun updateLutMix(v: Float) {
        lutMix = v.coerceIn(0f, 1f); settings.lutMix = lutMix
        pushLook()
    }

    fun selectDigicam(style: DigicamStyle) {
        digicam = style; settings.digicam = style.name
        dateStamp = settings.stampFor(style.name, style.stampDefault)
        pushLook()
    }

    fun toggleDateStamp() {
        dateStamp = !dateStamp
        settings.setStampFor(digicam.name, dateStamp)
    }

    fun toggleDigicamMovie() {
        if (recording) return
        digicamMovie = !digicamMovie
        bind()
    }

    fun importLut(uri: Uri) {
        activity.lifecycleScope.launch {
            try {
                val entry = withContext(Dispatchers.IO) { lutLibrary.import(uri).also { it.lut } }
                luts = lutLibrary.entries()
                selectLut(entry.id)
                message = "Imported ${entry.name}"
            } catch (t: Throwable) {
                message = "Could not import LUT: ${t.message}"
            }
        }
    }

    fun deleteLut(entry: LutEntry) {
        if (lutLibrary.delete(entry)) {
            if (lutId == entry.id) selectLut(null)
            luts = lutLibrary.entries()
        }
    }

    /** Sends the current look to the GL preview. */
    private fun pushLook() {
        if (mode == CaptureMode.DIGICAM) {
            val s = digicam
            processor.state = RenderState(lutMix = 0f, look = s.look, gridW = s.width, gridH = s.height, fpsCap = s.fpsCap)
            processor.setLut(null)
        } else {
            val entry = currentLut
            val lut = try { entry?.lut } catch (t: Throwable) {
                message = "LUT failed to load: ${t.message}"; null
            }
            processor.state = RenderState(lutMix = if (lut != null) lutMix else 0f, look = LookParams.NEUTRAL)
            processor.setLut(lut)
        }
    }

    // ---------------------------------------------------------------- capture
    /** Shutter button / volume key. Handles the self-timer and video start/stop. */
    fun shutter() {
        if (countdown > 0) { // second press cancels the timer
            timerJob?.cancel(); countdown = 0
            return
        }
        if (isVideo && recording) { stopRecording(); return }
        val action = if (isVideo) ::startRecording else ::takePhoto
        if (timer.seconds == 0) { action(); return }
        timerJob = activity.lifecycleScope.launch {
            for (s in timer.seconds downTo 1) { countdown = s; delay(1000) }
            countdown = 0
            action()
        }
    }

    private fun takePhoto() {
        val ic = imageCapture ?: return
        ic.flashMode = flash.toImageCapture()
        ic.targetRotation = deviceRotation
        val mirror = lensFacing == CameraSelector.LENS_FACING_FRONT && mirrorFront
        val style = if (mode == CaptureMode.DIGICAM) digicam else null
        val lutEntry = if (style == null) currentLut else null
        val crop = if (aspect == AspectMode.R1_1 && style == null) 1 to 1 else null
        val processed = style != null || (lutEntry != null && lutMix > 0f) || crop != null
        val stamp = dateStamp

        shutterTick++
        sound.play(MediaActionSound.SHUTTER_CLICK)
        busy++

        if (!processed) {
            // Fast path: CameraX writes the full-quality JPEG with correct EXIF straight to the Gallery.
            val opts = ImageCapture.OutputFileOptions.Builder(
                activity.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                PhotoPipeline.photoValues(PhotoPipeline.newName("IMG"), pending = false),
            ).setMetadata(ImageCapture.Metadata().apply { isReversedHorizontal = mirror }).build()
            ic.takePicture(opts, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    main.execute {
                        busy--
                        output.savedUri?.let { onSaved(it, isVideo = false, thumb = null) }
                    }
                }
                override fun onError(e: ImageCaptureException) {
                    main.execute { busy--; message = "Photo failed: ${e.message}" }
                }
            })
            return
        }

        ic.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val rotation = image.imageInfo.rotationDegrees
                val bitmap = try { image.toBitmap() } catch (t: Throwable) { null } finally { image.close() }
                main.execute {
                    if (bitmap == null) { busy--; message = "Photo failed: could not decode frame"; return@execute }
                    activity.lifecycleScope.launch {
                        try {
                            val lut = lutEntry?.lut
                            val saved = PhotoPipeline.process(
                                activity, bitmap,
                                PhotoRequest(rotation, mirror, crop, lut, lutMix, style, stamp),
                            )
                            onSaved(saved.uri, isVideo = false, thumb = saved.thumbnail)
                        } catch (t: Throwable) {
                            Log.e(TAG, "processing failed", t)
                            message = "Photo failed: ${t.message}"
                        } finally {
                            busy--
                        }
                    }
                }
            }
            override fun onError(e: ImageCaptureException) {
                main.execute { busy--; message = "Photo failed: ${e.message}" }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val vc = videoCapture ?: return
        vc.targetRotation = deviceRotation
        val name = PhotoPipeline.newName(if (mode == CaptureMode.DIGICAM) "DIGI" else "VID")
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/GlassCam")
        }
        val opts = MediaStoreOutputOptions.Builder(activity.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .build()
        var pending = vc.output.prepareRecording(activity, opts)
        val audio = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (audio) pending = pending.withAudioEnabled()
        if (flash == FlashMode.ON) camera?.cameraControl?.enableTorch(true)
        sound.play(MediaActionSound.START_VIDEO_RECORDING)
        recordSeconds = 0
        recording = true
        activeRecording = pending.start(main) { e ->
            when (e) {
                is VideoRecordEvent.Status -> recordSeconds = e.recordingStats.recordedDurationNanos / 1_000_000_000L
                is VideoRecordEvent.Finalize -> {
                    recording = false
                    activeRecording = null
                    camera?.cameraControl?.enableTorch(false)
                    val uri = e.outputResults.outputUri
                    if (uri != Uri.EMPTY) onSaved(uri, isVideo = true, thumb = null)
                    if (e.hasError() && uri == Uri.EMPTY) message = "Video failed (error ${e.error})"
                    bind() // apply any change that waited for the recording to end
                }
                else -> Unit
            }
        }
    }

    private fun stopRecording() {
        sound.play(MediaActionSound.STOP_VIDEO_RECORDING)
        activeRecording?.stop()
    }

    private fun onSaved(uri: Uri, isVideo: Boolean, thumb: Bitmap?) {
        lastUri = uri
        lastIsVideo = isVideo
        if (thumb != null) {
            thumbnail = thumb
            return
        }
        activity.lifecycleScope.launch {
            thumbnail = withContext(Dispatchers.IO) {
                try { activity.contentResolver.loadThumbnail(uri, Size(192, 192), null) } catch (t: Throwable) { null }
            } ?: thumbnail
        }
    }

    /** Shows the newest GlassCam photo in the thumbnail after a restart. */
    private fun loadLastCapture() {
        activity.lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    activity.contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        arrayOf(MediaStore.Images.Media._ID),
                        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?", arrayOf("Pictures/GlassCam%"),
                        "${MediaStore.Images.Media.DATE_ADDED} DESC",
                    )?.use { c ->
                        if (c.moveToFirst()) ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) else null
                    }
                } catch (t: Throwable) { null }
            }
            if (uri != null && lastUri == null) onSaved(uri, isVideo = false, thumb = null)
        }
    }

    /** Opens the last capture in the system gallery (Samsung Gallery on Galaxy phones). */
    fun openLast() {
        val uri = lastUri ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, if (lastIsVideo) "video/*" else "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { activity.startActivity(intent) } catch (t: Throwable) { message = "No gallery app found" }
    }

    private fun release() {
        orientationListener.disable()
        timerJob?.cancel()
        activeRecording?.stop()
        processor.release()
        cameraExecutor.shutdown()
        sound.release()
    }

    private fun FlashMode.toImageCapture(): Int = when (this) {
        FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashMode.ON -> ImageCapture.FLASH_MODE_ON
        FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
    }

    private companion object {
        const val TAG = "CameraSession"
    }
}
