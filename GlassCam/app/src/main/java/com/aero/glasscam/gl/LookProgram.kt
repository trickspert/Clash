package com.aero.glasscam.gl

import android.opengl.GLES11Ext
import android.opengl.GLES30
import com.aero.glasscam.look.Lut3D
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.pow

/**
 * The preview/video shader. The grading section mirrors LookMath.grade and ImageMath.process
 * (same order, same constants) so what you see is what the still pipeline saves.
 */
class LookProgram {

    private val program: Int
    private val aPos: Int
    private val aUv: Int
    private val uTex: Int
    private val uLut: Int
    private val uTexMatrix: Int
    private val uLutSize: Int
    private val uLutMix: Int
    private val uGrid: Int
    private val uTexel: Int
    private val uGain: Int
    private val uWarmth: Int
    private val uTint: Int
    private val uContrast: Int
    private val uSaturation: Int
    private val uBlackLift: Int
    private val uWhiteCut: Int
    private val uVignette: Int
    private val uGrain: Int
    private val uChroma: Int
    private val uSoftness: Int
    private val uTime: Int

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(QUAD.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(QUAD); position(0) }

    private var lutTex = 0
    private var lutSize = 0

    init {
        program = link(compile(GLES30.GL_VERTEX_SHADER, VERTEX), compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT))
        aPos = GLES30.glGetAttribLocation(program, "aPos")
        aUv = GLES30.glGetAttribLocation(program, "aUv")
        fun u(name: String) = GLES30.glGetUniformLocation(program, name)
        uTex = u("uTex"); uLut = u("uLut"); uTexMatrix = u("uTexMatrix"); uLutSize = u("uLutSize")
        uLutMix = u("uLutMix"); uGrid = u("uGrid"); uTexel = u("uTexel"); uGain = u("uGain")
        uWarmth = u("uWarmth"); uTint = u("uTint"); uContrast = u("uContrast"); uSaturation = u("uSaturation")
        uBlackLift = u("uBlackLift"); uWhiteCut = u("uWhiteCut"); uVignette = u("uVignette")
        uGrain = u("uGrain"); uChroma = u("uChroma"); uSoftness = u("uSoftness"); uTime = u("uTime")
    }

    /** Uploads [lut] as a GL_RGB16F 3D texture, or drops the current one when null. */
    fun setLut(lut: Lut3D?) {
        if (lut == null) {
            lutSize = 0
            return
        }
        if (lutTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            lutTex = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val buf = ByteBuffer.allocateDirect(lut.data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(lut.data).position(0)
        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, lut.size, lut.size, lut.size, 0,
            GLES30.GL_RGB, GLES30.GL_FLOAT, buf,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
        lutSize = lut.size
    }

    fun draw(oesTex: Int, texMatrix: FloatArray, width: Int, height: Int, s: RenderState, timeSec: Float) {
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(program)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES30.glUniform1i(uTex, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, if (lutSize > 0) lutTex else 0)
        GLES30.glUniform1i(uLut, 1)
        GLES30.glUniform1f(uLutSize, lutSize.toFloat())
        GLES30.glUniform1f(uLutMix, if (lutSize > 0) s.lutMix else 0f)

        GLES30.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)

        // Pixel grid in output orientation: style sizes are landscape.
        val gw: Float
        val gh: Float
        if (s.gridW > 0 && s.gridH > 0) {
            if (height > width) { gw = s.gridH.toFloat(); gh = s.gridW.toFloat() } else { gw = s.gridW.toFloat(); gh = s.gridH.toFloat() }
        } else { gw = 0f; gh = 0f }
        GLES30.glUniform2f(uGrid, gw, gh)
        GLES30.glUniform2f(uTexel, 1f / width, 1f / height)

        val p = s.look
        GLES30.glUniform1f(uGain, 2f.pow(p.exposure) * p.highlightGain)
        GLES30.glUniform1f(uWarmth, p.warmth)
        GLES30.glUniform1f(uTint, p.tint)
        GLES30.glUniform1f(uContrast, p.contrast)
        GLES30.glUniform1f(uSaturation, p.saturation)
        GLES30.glUniform1f(uBlackLift, p.blackLift)
        GLES30.glUniform1f(uWhiteCut, p.whiteCut)
        GLES30.glUniform1f(uVignette, p.vignette)
        GLES30.glUniform1f(uGrain, p.grain)
        GLES30.glUniform1f(uChroma, p.chromaShift)
        GLES30.glUniform1f(uSoftness, p.softness)
        GLES30.glUniform1f(uTime, timeSec % 97f)

        quad.position(0)
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 16, quad)
        GLES30.glEnableVertexAttribArray(aPos)
        quad.position(2)
        GLES30.glVertexAttribPointer(aUv, 2, GLES30.GL_FLOAT, false, 16, quad)
        GLES30.glEnableVertexAttribArray(aUv)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glDisableVertexAttribArray(aUv)
    }

    fun release() {
        if (lutTex != 0) GLES30.glDeleteTextures(1, intArrayOf(lutTex), 0)
        lutTex = 0
        GLES30.glDeleteProgram(program)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            throw IllegalStateException("shader compile failed: $log")
        }
        return s
    }

    private fun link(vs: Int, fs: Int): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            throw IllegalStateException("program link failed: $log")
        }
        return p
    }

    companion object {
        /** Triangle strip: x, y, u, v. */
        private val QUAD = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )

        private const val VERTEX = """#version 300 es
in vec4 aPos;
in vec2 aUv;
out vec2 vUv;
void main() {
    gl_Position = aPos;
    vUv = aUv;
}
"""

        private const val FRAGMENT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
precision highp sampler3D;

uniform samplerExternalOES uTex;
uniform sampler3D uLut;
uniform mat4 uTexMatrix;
uniform float uLutSize;
uniform float uLutMix;
uniform vec2 uGrid;
uniform vec2 uTexel;
uniform float uGain;
uniform float uWarmth;
uniform float uTint;
uniform float uContrast;
uniform float uSaturation;
uniform float uBlackLift;
uniform float uWhiteCut;
uniform float uVignette;
uniform float uGrain;
uniform float uChroma;
uniform float uSoftness;
uniform float uTime;

in vec2 vUv;
out vec4 fragColor;

vec3 cam(vec2 uv) {
    return texture(uTex, (uTexMatrix * vec4(clamp(uv, 0.0, 1.0), 0.0, 1.0)).xy).rgb;
}

vec3 fetch(vec2 uv) {
    if (uChroma > 0.0) {
        return vec3(cam(uv + vec2(uChroma, 0.0)).r, cam(uv).g, cam(uv - vec2(uChroma, 0.0)).b);
    }
    return cam(uv);
}

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    vec2 uv = vUv;
    vec2 cell = uTexel;
    if (uGrid.x > 0.0) {
        uv = (floor(uv * uGrid) + 0.5) / uGrid;
        cell = 1.0 / uGrid;
    }
    vec3 c = fetch(uv);
    if (uSoftness > 0.0) {
        vec2 o = cell * (0.75 + uSoftness * 1.5);
        vec3 blur = (fetch(uv + o) + fetch(uv - o) + fetch(uv + vec2(o.x, -o.y)) + fetch(uv + vec2(-o.x, o.y))) * 0.25;
        c = mix(c, blur, uSoftness);
    }
    if (uLutMix > 0.0) {
        vec3 coord = (clamp(c, 0.0, 1.0) * (uLutSize - 1.0) + 0.5) / uLutSize;
        c = mix(c, texture(uLut, coord).rgb, uLutMix);
    }

    // ---- mirrors LookMath.grade ----
    c = c * uGain * vec3(1.0 + 0.10 * uWarmth, 1.0 - 0.08 * uTint, 1.0 - 0.10 * uWarmth);
    c = clamp(c, 0.0, 1.0);
    c = (c - 0.5) * uContrast + 0.5;
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = vec3(l) + (c - vec3(l)) * uSaturation;
    c = clamp(uBlackLift + clamp(c, 0.0, 1.0) * (1.0 - uBlackLift - uWhiteCut), 0.0, 1.0);

    if (uVignette > 0.0) {
        float d = length(vUv - 0.5) * 1.41421356;
        c *= 1.0 - uVignette * smoothstep(0.35, 1.0, d);
    }
    if (uGrain > 0.0) {
        vec2 px = floor(uv / cell) + vec2(uTime * 13.0, uTime * 7.0);
        float n = hash(px) - 0.5;
        c += vec3(n + 0.35 * (hash(px + 17.0) - 0.5), n, n + 0.35 * (hash(px + 31.0) - 0.5)) * uGrain;
    }
    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""
    }
}
