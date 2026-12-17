package com.aero.glasscam.look

/**
 * The looks that ship with the app. Each one is generated procedurally into a 33^3 LUT the first
 * time it is used, so there are no binary assets. Imported .cube files go through the same path.
 */
data class BuiltInLook(val id: String, val name: String, private val build: (FloatArray) -> Unit) {
    val lut: Lut3D by lazy { Lut3D.fromFunction(SIZE, build) }

    companion object {
        const val SIZE = 33
    }
}

object BuiltInLuts {
    private val P = LookMath

    val all: List<BuiltInLook> = listOf(
        BuiltInLook("golden", "Golden") { c ->
            P.grade(c, LookParams(warmth = 0.35f, contrast = 1.06f, saturation = 1.10f, blackLift = 0.025f))
            P.splitTone(c, floatArrayOf(0.03f, 0.01f, -0.02f), floatArrayOf(0.05f, 0.03f, -0.05f))
            P.shoulder(c, 0.25f)
        },
        BuiltInLook("portrait", "Portrait") { c ->
            P.grade(c, LookParams(warmth = 0.15f, contrast = 0.92f, saturation = 0.90f, blackLift = 0.02f))
            P.splitTone(c, floatArrayOf(0.0f, 0.01f, 0.02f), floatArrayOf(0.03f, 0.015f, -0.01f))
            P.shoulder(c, 0.35f)
        },
        BuiltInLook("teal_orange", "Teal Orange") { c ->
            P.grade(c, LookParams(contrast = 1.12f, saturation = 1.05f))
            P.splitTone(c, floatArrayOf(-0.06f, 0.02f, 0.07f), floatArrayOf(0.08f, 0.02f, -0.06f))
        },
        BuiltInLook("chrome", "Chrome") { c ->
            P.grade(c, LookParams(contrast = 1.14f, saturation = 0.72f, warmth = -0.05f))
            P.splitTone(c, floatArrayOf(-0.01f, 0.0f, 0.03f), floatArrayOf(0.02f, 0.01f, 0.0f))
            P.sCurve(c, 0.15f)
        },
        BuiltInLook("vivid", "Vivid") { c ->
            P.grade(c, LookParams(contrast = 1.18f, saturation = 1.40f, warmth = -0.04f))
            P.shoulder(c, 0.2f)
        },
        BuiltInLook("faded", "Faded") { c ->
            P.grade(c, LookParams(contrast = 0.90f, saturation = 0.80f, blackLift = 0.10f, whiteCut = 0.05f))
            P.splitTone(c, floatArrayOf(-0.02f, 0.03f, 0.03f), floatArrayOf(0.03f, 0.02f, 0.0f))
        },
        BuiltInLook("bleach", "Bleach") { c ->
            val m = LookMath.luma(c[0], c[1], c[2])
            for (i in 0 until 3) {
                val x = c[i]
                val overlay = if (m < 0.5f) 2f * x * m else 1f - 2f * (1f - x) * (1f - m)
                c[i] = LookMath.mix(x, overlay, 0.7f)
            }
            P.grade(c, LookParams(contrast = 1.10f, saturation = 0.60f))
        },
        BuiltInLook("neon", "Neon") { c ->
            P.grade(c, LookParams(contrast = 1.10f, saturation = 1.25f, tint = 0.15f))
            P.splitTone(c, floatArrayOf(0.02f, -0.02f, 0.09f), floatArrayOf(0.07f, -0.01f, 0.04f))
        },
        BuiltInLook("noir", "Noir") { c ->
            P.toMono(c, 0.45f, 0.45f, 0.10f)
            P.sCurve(c, 0.65f)
        },
        BuiltInLook("mono_soft", "Mono Soft") { c ->
            P.toMono(c, 0.30f, 0.59f, 0.11f)
            P.grade(c, LookParams(contrast = 0.88f, blackLift = 0.04f))
            P.shoulder(c, 0.3f)
        },
    )

    fun byId(id: String): BuiltInLook? = all.firstOrNull { it.id == id }
}
