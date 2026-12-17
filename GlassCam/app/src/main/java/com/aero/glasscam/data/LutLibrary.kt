package com.aero.glasscam.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.aero.glasscam.look.BuiltInLuts
import com.aero.glasscam.look.CubeParser
import com.aero.glasscam.look.Lut3D
import java.io.File

/** One entry in the LUT strip: a built-in look or an imported .cube file. */
class LutEntry(val id: String, val name: String, val imported: Boolean, private val loader: () -> Lut3D) {
    val lut: Lut3D by lazy(loader)
}

/**
 * Built-in looks plus .cube files the user imported. Imports are validated by parsing, then copied
 * to app storage (files/luts) so they survive the original file being moved or deleted.
 */
class LutLibrary(private val context: Context) {

    private val dir = File(context.filesDir, "luts").apply { mkdirs() }

    fun entries(): List<LutEntry> {
        val builtIns = BuiltInLuts.all.map { look -> LutEntry("builtin:${look.id}", look.name, false) { look.lut } }
        val imported = (dir.listFiles { f -> f.isFile && f.name.endsWith(".cube", ignoreCase = true) } ?: emptyArray())
            .sortedBy { it.lastModified() }
            .map { f -> LutEntry("file:${f.name}", displayName(f), true) { CubeParser.parse(f.readText()).lut } }
        return builtIns + imported
    }

    /** Imports a .cube from a SAF uri. Throws CubeFormatException with a readable message on bad files. */
    fun import(uri: Uri): LutEntry {
        val resolver = context.contentResolver
        val text = resolver.openInputStream(uri)?.use { it.readBytes() }?.let {
            require(it.size <= MAX_BYTES) { "LUT file is larger than ${MAX_BYTES / 1_000_000} MB" }
            String(it, Charsets.UTF_8)
        } ?: error("cannot read the selected file")
        val parsed = CubeParser.parse(text) // validate before copying
        val original = queryName(uri) ?: "Imported.cube"
        val base = original.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _.-]"), "_").take(40).ifBlank { "LUT" }
        var file = File(dir, "$base.cube")
        var n = 2
        while (file.exists()) file = File(dir, "$base ($n).cube").also { n++ }
        file.writeText(text)
        return LutEntry("file:${file.name}", parsed.title?.takeIf { it.isNotBlank() } ?: displayName(file), true) { parsed.lut }
    }

    fun delete(entry: LutEntry): Boolean {
        if (!entry.imported) return false
        return File(dir, entry.id.removePrefix("file:")).delete()
    }

    private fun displayName(f: File) = f.name.removeSuffix(".cube").removeSuffix(".CUBE")

    private fun queryName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private companion object {
        const val MAX_BYTES = 20_000_000
    }
}
