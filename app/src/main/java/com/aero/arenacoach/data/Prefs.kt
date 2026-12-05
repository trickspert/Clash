package com.aero.arenacoach.data

import android.content.Context

/** App settings. The API key stays in this app's private storage on the phone and is only sent to api.anthropic.com. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("arena_coach", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var deck: String
        get() = sp.getString("deck", "") ?: ""
        set(v) = sp.edit().putString("deck", v).apply()

    var playerLevelNotes: String
        get() = sp.getString("player_notes", "") ?: ""
        set(v) = sp.edit().putString("player_notes", v).apply()

    var maxFrames: Int
        get() = sp.getInt("max_frames", 30)
        set(v) = sp.edit().putInt("max_frames", v.coerceIn(8, 60)).apply()
}
