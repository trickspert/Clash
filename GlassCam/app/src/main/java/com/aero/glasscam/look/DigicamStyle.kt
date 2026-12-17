package com.aero.glasscam.look

/**
 * Old digital camera emulations. Each style fixes the saved resolution, the JPEG quality
 * (real compression artefacts, applied twice for the phone cam) and the colour character.
 *
 * The values are tuned by eye against the look of each class of camera; they are not measured
 * from any specific device.
 */
enum class DigicamStyle(
    val title: String,
    val era: String,
    val description: String,
    val width: Int,
    val height: Int,
    val jpegQuality: Int,
    val doubleJpeg: Boolean,
    val stampDefault: Boolean,
    /** ARGB colour of the burned-in date. */
    val stampColor: Long,
    /** Preview / video frame cap, 0 = no cap. Old cameras previewed and filmed at low rates. */
    val fpsCap: Int,
    val look: LookParams,
) {
    CCD_2003(
        title = "CCD Compact",
        era = "2003",
        description = "3MP CCD point-and-shoot. Punchy colour, hot highlights, hard flash.",
        width = 2048, height = 1536,
        jpegQuality = 82, doubleJpeg = false,
        stampDefault = false, stampColor = 0xFFFF8A1C,
        fpsCap = 0,
        look = LookParams(
            exposure = 0.15f, highlightGain = 1.18f, contrast = 1.12f, saturation = 1.28f,
            warmth = -0.08f, tint = 0.05f, vignette = 0.12f, grain = 0.035f,
            chromaShift = 0.0008f, softness = 0.15f,
        ),
    ),
    FLIP_PHONE_VGA(
        title = "Flip Phone",
        era = "2004",
        description = "VGA phone camera. 640x480, green cast, smeared detail, heavy JPEG.",
        width = 640, height = 480,
        jpegQuality = 30, doubleJpeg = true,
        stampDefault = false, stampColor = 0xFFFFFFFF,
        fpsCap = 15,
        look = LookParams(
            highlightGain = 1.08f, contrast = 0.88f, saturation = 0.82f, warmth = -0.10f,
            tint = -0.45f, blackLift = 0.05f, vignette = 0.25f, grain = 0.07f,
            chromaShift = 0.0025f, softness = 0.55f,
        ),
    ),
    POINT_SHOOT_2007(
        title = "Point & Shoot",
        era = "2007",
        description = "5MP family camera. Warm, saturated, orange date stamp.",
        width = 2592, height = 1944,
        jpegQuality = 85, doubleJpeg = false,
        stampDefault = true, stampColor = 0xFFFF7A00,
        fpsCap = 0,
        look = LookParams(
            exposure = 0.05f, highlightGain = 1.08f, contrast = 1.06f, saturation = 1.20f,
            warmth = 0.40f, tint = 0.05f, blackLift = 0.015f, vignette = 0.15f, grain = 0.03f,
            chromaShift = 0.001f, softness = 0.10f,
        ),
    ),
    WEBCAM_240(
        title = "Webcam",
        era = "2001",
        description = "320x240 toy / webcam. Washed out, blue, chunky pixels, dark corners.",
        width = 320, height = 240,
        jpegQuality = 55, doubleJpeg = false,
        stampDefault = false, stampColor = 0xFF7CFF6B,
        fpsCap = 15,
        look = LookParams(
            exposure = 0.20f, highlightGain = 1.10f, contrast = 0.80f, saturation = 0.75f,
            warmth = -0.35f, blackLift = 0.09f, whiteCut = 0.04f, vignette = 0.55f,
            grain = 0.09f, chromaShift = 0.003f, softness = 0.35f,
        ),
    );

    val megapixels: String
        get() {
            val mp = width * height / 1_000_000f
            return if (mp < 1f) "${width}x$height" else String.format(java.util.Locale.US, "%.1fMP", mp)
        }

    companion object {
        fun byName(name: String?): DigicamStyle = entries.firstOrNull { it.name == name } ?: CCD_2003
    }
}
