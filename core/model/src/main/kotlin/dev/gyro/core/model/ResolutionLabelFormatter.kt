package dev.gyro.core.model

import java.util.Locale

private const val RES_4K_SHORT = 2160
private const val RES_4K_LONG = 3840
private const val RES_2K_SHORT = 1440
private const val RES_2K_LONG = 2560
private const val RES_2K_ULTRAWIDE_MIN_SHORT = 1200
private const val RES_1080P_SHORT = 1080
private const val RES_1080P_LONG = 1920
private const val RES_720P_SHORT = 720
private const val RES_720P_LONG = 1280
private const val RES_480P = 480
private const val RES_360P = 360

/**
 * Formats a canonical resolution label (`4K`, `2K`, `1080p`/`1080P`, `720p`/`720P`, `480p`, ...)
 * from pixel dimensions. Handles landscape, portrait, ultrawide cinema, and single-dimension input.
 */
fun formatResolutionLabel(
    width: Int,
    height: Int,
    uppercaseP: Boolean = false,
): String? = when {
    width > 0 && height > 0 -> formatDualDimensionResolution(width, height, uppercaseP)
    height > 0 -> formatResolutionTier(height, uppercaseP)
    width > 0 -> formatWidthOnlyResolution(width, uppercaseP)
    else -> null
}

/**
 * Parses a free-form resolution specification (e.g. `"1920x1080"`, `"1080p"`) into a canonical label.
 */
fun formatResolutionLabel(
    raw: String?,
    uppercaseP: Boolean = false,
): String? {
    val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
    if (clean.isEmpty()) return null
    val shortEdge = if ('x' in clean) {
        val parts = clean.split('x')
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        if (w <= 0 || h <= 0) return null
        minOf(w, h)
    } else {
        clean.removeSuffix("p").toIntOrNull()?.takeIf { it > 0 } ?: return null
    }
    return formatResolutionTier(shortEdge, uppercaseP)
}

private fun formatDualDimensionResolution(
    width: Int,
    height: Int,
    uppercaseP: Boolean,
): String {
    val longSide = maxOf(width, height)
    val shortSide = minOf(width, height)
    val tier = when {
        shortSide >= RES_4K_SHORT || longSide >= RES_4K_LONG -> RES_4K_SHORT
        shortSide >= RES_2K_SHORT ||
            (longSide >= RES_2K_LONG && shortSide >= RES_2K_ULTRAWIDE_MIN_SHORT) -> RES_2K_SHORT
        shortSide >= RES_1080P_SHORT || longSide >= RES_1080P_LONG -> RES_1080P_SHORT
        shortSide >= RES_720P_SHORT || longSide >= RES_720P_LONG -> RES_720P_SHORT
        else -> shortSide
    }
    return formatResolutionTier(tier, uppercaseP)
}

private fun formatWidthOnlyResolution(width: Int, uppercaseP: Boolean): String? = when {
    width >= RES_4K_LONG -> "4K"
    width >= RES_2K_LONG -> "2K"
    width >= RES_1080P_LONG -> formatP(RES_1080P_SHORT, uppercaseP)
    width >= RES_720P_LONG -> formatP(RES_720P_SHORT, uppercaseP)
    else -> null
}

private fun formatResolutionTier(shortEdge: Int, uppercaseP: Boolean): String = when {
    shortEdge >= RES_4K_SHORT -> "4K"
    shortEdge >= RES_2K_SHORT -> "2K"
    shortEdge >= RES_1080P_SHORT -> formatP(RES_1080P_SHORT, uppercaseP)
    shortEdge >= RES_720P_SHORT -> formatP(RES_720P_SHORT, uppercaseP)
    shortEdge >= RES_480P -> formatP(RES_480P, uppercaseP)
    shortEdge >= RES_360P -> formatP(RES_360P, uppercaseP)
    else -> formatP(shortEdge, uppercaseP)
}

private fun formatP(value: Int, uppercaseP: Boolean): String =
    if (uppercaseP) "${value}P" else "${value}p"
