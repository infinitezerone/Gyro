package dev.gyro.feature.history

/**
 * Formats a compact video resolution label (e.g. `4K`, `1440p`, `1080p`, `720p`) from dimensions.
 * Handles landscape, portrait (`1080x1920`), and ultrawide cinema (`1920x800`, `3840x1600`).
 */
fun formatResolutionLabel(width: Int, height: Int): String? = when {
    width > 0 && height > 0 -> formatDualDimensionResolution(width, height)
    height > 0 -> formatHeightOnlyResolution(height)
    width > 0 -> formatWidthOnlyResolution(width)
    else -> null
}

private fun formatDualDimensionResolution(width: Int, height: Int): String {
    val longSide = maxOf(width, height)
    val shortSide = minOf(width, height)
    return when {
        shortSide >= 2160 || longSide >= 3840 -> "4K"
        shortSide >= 1440 || (longSide >= 2560 && shortSide >= 1200) -> "1440p"
        shortSide >= 1080 || longSide >= 1920 -> "1080p"
        shortSide >= 720 || longSide >= 1280 -> "720p"
        else -> "${shortSide}p"
    }
}

private fun formatHeightOnlyResolution(height: Int): String = when {
    height >= 2160 -> "4K"
    height >= 1440 -> "1440p"
    height >= 1080 -> "1080p"
    height >= 720 -> "720p"
    else -> "${height}p"
}

private fun formatWidthOnlyResolution(width: Int): String? = when {
    width >= 3840 -> "4K"
    width >= 2560 -> "1440p"
    width >= 1920 -> "1080p"
    width >= 1280 -> "720p"
    else -> null
}
