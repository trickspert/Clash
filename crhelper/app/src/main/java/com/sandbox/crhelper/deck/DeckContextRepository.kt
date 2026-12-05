package com.sandbox.crhelper.deck

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Loads the deck-context database. `files/decks.json` (pushed with adb or written by a future
 * editor) overrides the bundled `assets/decks.json`; a broken override falls back to the asset.
 */
class DeckContextRepository(private val context: Context) {

    fun load(): DeckDb {
        readOverride("decks.json")?.let { text ->
            try {
                return DeckParser.parse(text)
            } catch (e: Exception) {
                Log.w(TAG, "files/decks.json is invalid, using the bundled one: ${e.message}")
            }
        }
        return DeckParser.parse(readAsset("decks.json"))
    }

    fun readAsset(name: String): String = context.assets.open(name).use { it.readBytes().decodeToString() }

    /** Text of files/<name> if present, else null. */
    fun readOverride(name: String): String? =
        File(context.filesDir, name).takeIf { it.isFile }?.readText()

    /** Override if present and accepted by [parse], else the asset. */
    fun <T> loadOverridable(name: String, parse: (String) -> T): T {
        readOverride(name)?.let { text ->
            try { return parse(text) } catch (e: Exception) { Log.w(TAG, "files/$name invalid: ${e.message}") }
        }
        return parse(readAsset(name))
    }

    companion object { private const val TAG = "DeckRepo" }
}
