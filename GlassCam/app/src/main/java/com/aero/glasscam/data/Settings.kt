package com.aero.glasscam.data

import android.content.Context

enum class CaptureMode(val label: String) { DIGICAM("DIGICAM"), PHOTO("PHOTO"), VIDEO("VIDEO") }

enum class FlashMode(val label: String) { AUTO("Auto"), ON("On"), OFF("Off") }

/** Viewfinder / photo aspect. [w]:[h] in landscape terms. */
enum class AspectMode(val label: String, val w: Int, val h: Int) {
    R4_3("4:3", 4, 3), R16_9("16:9", 16, 9), R1_1("1:1", 1, 1)
}

enum class TimerMode(val label: String, val seconds: Int) { OFF("Off", 0), T3("3s", 3), T10("10s", 10) }

/** Small typed wrapper over SharedPreferences for everything the user picks. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("glasscam", Context.MODE_PRIVATE)

    var mode: CaptureMode
        get() = enumOr(p.getString("mode", null), CaptureMode.PHOTO)
        set(v) = p.edit().putString("mode", v.name).apply()
    var flash: FlashMode
        get() = enumOr(p.getString("flash", null), FlashMode.OFF)
        set(v) = p.edit().putString("flash", v.name).apply()
    var aspect: AspectMode
        get() = enumOr(p.getString("aspect", null), AspectMode.R4_3)
        set(v) = p.edit().putString("aspect", v.name).apply()
    var timer: TimerMode
        get() = enumOr(p.getString("timer", null), TimerMode.OFF)
        set(v) = p.edit().putString("timer", v.name).apply()
    var grid: Boolean
        get() = p.getBoolean("grid", false)
        set(v) = p.edit().putBoolean("grid", v).apply()
    var mirrorFront: Boolean
        get() = p.getBoolean("mirror", true)
        set(v) = p.edit().putBoolean("mirror", v).apply()
    var video4k: Boolean
        get() = p.getBoolean("video4k", false)
        set(v) = p.edit().putBoolean("video4k", v).apply()
    var lutId: String?
        get() = p.getString("lut", null)
        set(v) = p.edit().putString("lut", v).apply()
    var lutMix: Float
        get() = p.getFloat("lutMix", 1f)
        set(v) = p.edit().putFloat("lutMix", v).apply()
    var digicam: String?
        get() = p.getString("digicam", null)
        set(v) = p.edit().putString("digicam", v).apply()
    /** Per style, so the 2007 camera can keep its stamp while the others don't. */
    fun stampFor(style: String, default: Boolean) = p.getBoolean("stamp_$style", default)
    fun setStampFor(style: String, on: Boolean) = p.edit().putBoolean("stamp_$style", on).apply()

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
