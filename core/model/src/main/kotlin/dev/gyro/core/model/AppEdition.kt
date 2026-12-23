package dev.gyro.core.model

/**
 * Build-time edition capabilities injected via Hilt from product flavors (`standard` vs `ai`).
 */
data class AppEdition(
    val aiSubtitlesEnabled: Boolean = true,
)
