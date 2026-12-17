package com.aero.glasscam.look

/**
 * Parser for Adobe/Resolve .cube 3D LUT files (the format almost every LUT pack ships in).
 *
 * Supported: TITLE, LUT_3D_SIZE, DOMAIN_MIN, DOMAIN_MAX, comments (#), blank lines.
 * Not supported: 1D LUTs (LUT_1D_SIZE) and shaper LUTs; they are rejected with a clear message.
 */
object CubeParser {

    class CubeFormatException(message: String) : Exception(message)

    data class Result(val title: String?, val lut: Lut3D)

    fun parse(text: String): Result {
        var title: String? = null
        var size = -1
        val domainMin = floatArrayOf(0f, 0f, 0f)
        val domainMax = floatArrayOf(1f, 1f, 1f)
        var data: FloatArray? = null
        var count = 0
        var lineNo = 0

        for (raw in text.lineSequence()) {
            lineNo++
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val first = line[0]
            if (first.isLetter()) {
                val key = line.substringBefore(' ').substringBefore('\t').uppercase()
                val rest = line.substring(key.length).trim()
                when (key) {
                    "TITLE" -> title = rest.trim('"')
                    "LUT_3D_SIZE" -> {
                        size = rest.toIntOrNull()
                            ?: throw CubeFormatException("Line $lineNo: bad LUT_3D_SIZE '$rest'")
                        if (size !in 2..256) throw CubeFormatException("LUT_3D_SIZE $size is out of range (2..256)")
                        data = FloatArray(size * size * size * 3)
                    }
                    "LUT_1D_SIZE" -> throw CubeFormatException("1D LUTs are not supported, use a 3D .cube")
                    "DOMAIN_MIN" -> readTriplet(rest, lineNo).copyInto(domainMin)
                    "DOMAIN_MAX" -> readTriplet(rest, lineNo).copyInto(domainMax)
                    // Other keywords (LUT_3D_INPUT_RANGE, LUT_IN_VIDEO_RANGE, ...) are ignored.
                    else -> Unit
                }
                continue
            }
            val d = data ?: throw CubeFormatException("Line $lineNo: data before LUT_3D_SIZE")
            if (count >= d.size / 3) throw CubeFormatException("Too many entries: expected ${d.size / 3}")
            val t = readTriplet(line, lineNo)
            for (ch in 0 until 3) {
                val span = domainMax[ch] - domainMin[ch]
                d[count * 3 + ch] = if (span > 0f) clamp01((t[ch] - domainMin[ch]) / span) else clamp01(t[ch])
            }
            count++
        }

        val d = data ?: throw CubeFormatException("No LUT_3D_SIZE found, is this a 3D .cube file?")
        if (count != d.size / 3) throw CubeFormatException("Expected ${d.size / 3} entries, found $count")
        return Result(title, Lut3D(size, d))
    }

    /** Writes a LUT back out as .cube text (used for the built-in looks export and tests). */
    fun write(lut: Lut3D, title: String): String = buildString {
        append("TITLE \"").append(title).append("\"\n")
        append("LUT_3D_SIZE ").append(lut.size).append('\n')
        val d = lut.data
        var i = 0
        while (i < d.size) {
            append(fmt(d[i])).append(' ').append(fmt(d[i + 1])).append(' ').append(fmt(d[i + 2])).append('\n')
            i += 3
        }
    }

    private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.6f", v)

    private fun readTriplet(s: String, lineNo: Int): FloatArray {
        val parts = s.split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.size < 3) throw CubeFormatException("Line $lineNo: expected 3 numbers, got '$s'")
        return FloatArray(3) {
            parts[it].toFloatOrNull() ?: throw CubeFormatException("Line $lineNo: '${parts[it]}' is not a number")
        }
    }
}
