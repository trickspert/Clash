package com.sandbox.crhelper.ui

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("crhelper", Context.MODE_PRIVATE)

    var deckId: String
        get() = sp.getString("deck_id", "hog_2_6") ?: "hog_2_6"
        set(v) = sp.edit().putString("deck_id", v).apply()

    /** Capture rate, 15..30. */
    var fps: Int
        get() = sp.getInt("fps", 20).coerceIn(15, 30)
        set(v) = sp.edit().putInt("fps", v.coerceIn(15, 30)).apply()

    /** Guide layer opacity. Capped at 0.8 on Android 12+ so touches pass through (see OverlayService). */
    var opacity: Float
        get() = sp.getFloat("opacity", 0.75f).coerceIn(0.2f, 1f)
        set(v) = sp.edit().putFloat("opacity", v.coerceIn(0.2f, 1f)).apply()

    var showDebug: Boolean
        get() = sp.getBoolean("show_debug", true)
        set(v) = sp.edit().putBoolean("show_debug", v).apply()

    var showRois: Boolean
        get() = sp.getBoolean("show_rois", false)
        set(v) = sp.edit().putBoolean("show_rois", v).apply()

    var simAutoPlay: Boolean
        get() = sp.getBoolean("sim_autoplay", true)
        set(v) = sp.edit().putBoolean("sim_autoplay", v).apply()

    /** Panel window geometry in px; -1 = not set yet. */
    var panelX: Int
        get() = sp.getInt("panel_x", -1)
        set(v) = sp.edit().putInt("panel_x", v).apply()
    var panelY: Int
        get() = sp.getInt("panel_y", -1)
        set(v) = sp.edit().putInt("panel_y", v).apply()
    var panelW: Int
        get() = sp.getInt("panel_w", -1)
        set(v) = sp.edit().putInt("panel_w", v).apply()
    var panelH: Int
        get() = sp.getInt("panel_h", -1)
        set(v) = sp.edit().putInt("panel_h", v).apply()
}
