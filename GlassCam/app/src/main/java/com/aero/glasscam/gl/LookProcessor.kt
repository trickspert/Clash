package com.aero.glasscam.gl

import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.aero.glasscam.look.LookParams
import com.aero.glasscam.look.Lut3D
import java.util.concurrent.Executor

/** Everything the shader needs for one frame. Immutable; swapped atomically from the UI thread. */
data class RenderState(
    val lutMix: Float = 1f,
    val look: LookParams = LookParams.NEUTRAL,
    /** Landscape pixel grid of the emulated sensor, 0 = full resolution. */
    val gridW: Int = 0,
    val gridH: Int = 0,
    /** Frame cap for preview and video, 0 = none. */
    val fpsCap: Int = 0,
)

/**
 * CameraX SurfaceProcessor that renders the camera stream through [LookProgram] into every output
 * CameraX hands it (the preview, and the video encoder while recording). One GL thread, one
 * context; all CameraX callbacks arrive on [executor], which is that thread.
 */
class LookProcessor : SurfaceProcessor {

    private val thread = HandlerThread("GlassCam-GL").apply { start() }
    private val handler = Handler(thread.looper)
    val executor = Executor { handler.post(it) }

    @Volatile var state: RenderState = RenderState()

    /** Set by [setLut] from any thread; consumed on the GL thread before the next frame. */
    @Volatile private var pendingLut: Lut3D? = null
    @Volatile private var lutDirty = false

    private var egl: EglCore? = null
    private var program: LookProgram? = null
    private var glFailed = false
    private var released = false

    private class Input(val texture: SurfaceTexture, val surface: Surface, val oesTex: Int)
    private var input: Input? = null
    private val outputs = LinkedHashMap<SurfaceOutput, EGLSurface>()

    private val stMatrix = FloatArray(16)
    private val outMatrix = FloatArray(16)
    private var lastRenderNs = 0L
    private val startNs = System.nanoTime()

    fun setLut(lut: Lut3D?) {
        pendingLut = lut
        lutDirty = true
    }

    /** Builds a CameraEffect for [targets] (CameraEffect.PREVIEW, or PREVIEW | VIDEO_CAPTURE). */
    fun effect(targets: Int, onError: (Throwable) -> Unit): CameraEffect = LookEffect(targets, this, onError)

    private class LookEffect(targets: Int, p: LookProcessor, onError: (Throwable) -> Unit) :
        CameraEffect(targets, p.executor, p, { t -> onError(t) })

    private fun ensureGl(): Boolean {
        if (glFailed || released) return false
        if (egl != null) return true
        return try {
            egl = EglCore()
            program = LookProgram()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "GL init failed", t)
            glFailed = true
            false
        }
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (!ensureGl()) {
            request.willNotProvideSurface()
            return
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(tex)
        st.setDefaultBufferSize(request.resolution.width, request.resolution.height)
        val surface = Surface(st)
        val slot = Input(st, surface, tex)
        input = slot
        st.setOnFrameAvailableListener({ onFrame(slot) }, handler)
        request.provideSurface(surface, executor) {
            st.setOnFrameAvailableListener(null)
            st.release()
            surface.release()
            if (!released && egl?.makeCurrentPbuffer() == true) GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
            if (input === slot) input = null
        }
    }

    override fun onOutputSurface(output: SurfaceOutput) {
        if (!ensureGl()) {
            output.close()
            return
        }
        val surface = output.getSurface(executor) {
            outputs.remove(output)?.let { egl?.releaseSurface(it) }
            output.close()
        }
        try {
            outputs[output] = egl!!.createWindowSurface(surface)
        } catch (t: Throwable) {
            Log.e(TAG, "output surface failed", t)
            output.close()
        }
    }

    private fun onFrame(slot: Input) {
        val core = egl ?: return
        val prog = program ?: return
        if (released) return
        core.makeCurrentPbuffer()
        try {
            slot.texture.updateTexImage()
        } catch (t: Throwable) {
            return // surface abandoned during a rebind
        }
        if (slot !== input || outputs.isEmpty()) return

        val s = state
        val ts = slot.texture.timestamp
        if (s.fpsCap > 0 && lastRenderNs != 0L && ts - lastRenderNs < 900_000_000L / s.fpsCap) return
        lastRenderNs = ts

        if (lutDirty) {
            lutDirty = false
            prog.setLut(pendingLut)
        }
        slot.texture.getTransformMatrix(stMatrix)
        val t = (System.nanoTime() - startNs) / 1e9f

        for ((out, eglSurface) in outputs) {
            if (!core.makeCurrent(eglSurface)) continue
            out.updateTransformMatrix(outMatrix, stMatrix)
            prog.draw(slot.oesTex, outMatrix, out.size.width, out.size.height, s, t)
            core.setPresentationTime(eglSurface, ts)
            core.swap(eglSurface)
        }
    }

    /** Tears down GL and the thread. The processor cannot be used afterwards. */
    fun release() {
        handler.post {
            released = true
            input?.let {
                it.texture.setOnFrameAvailableListener(null)
            }
            egl?.let { core ->
                core.makeCurrentPbuffer()
                program?.release()
                for ((out, s) in outputs) {
                    core.releaseSurface(s)
                    out.close()
                }
                outputs.clear()
                core.release()
            }
            egl = null
            program = null
            thread.quitSafely()
        }
    }

    private companion object {
        const val TAG = "LookProcessor"
    }
}
