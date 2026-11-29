package dev.gyro.core.model

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class SubtitleStylePreset(
    val id: String,
    val name: String,
    val scale: Double,
    val positionPercent: Long,
    val colorHex: String,
    val borderSize: Double,
    val backColorHex: String,
) {
    fun matches(
        scale: Double,
        positionPercent: Long,
        colorHex: String,
        borderSize: Double,
        backColorHex: String,
    ): Boolean = abs(this.scale - scale) < 0.05 &&
        this.positionPercent == positionPercent &&
        this.colorHex.equals(colorHex, ignoreCase = true) &&
        abs(this.borderSize - borderSize) < 0.15 &&
        this.backColorHex.equals(backColorHex, ignoreCase = true)
}

object BuiltInSubtitleStylePresets {
    const val ID_STANDARD = "builtin_standard"
    const val ID_CINEMA_YELLOW = "builtin_cinema_yellow"
    const val ID_HIGH_CONTRAST = "builtin_high_contrast"

    val all: List<SubtitleStylePreset> = listOf(
        SubtitleStylePreset(
            id = ID_STANDARD,
            name = "标准白字",
            scale = 1.0,
            positionPercent = 100L,
            colorHex = SUBTITLE_COLOR_WHITE,
            borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
            backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
        ),
        SubtitleStylePreset(
            id = ID_CINEMA_YELLOW,
            name = "影院暖黄",
            scale = 1.0,
            positionPercent = 100L,
            colorHex = SUBTITLE_COLOR_YELLOW,
            borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
            backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
        ),
        SubtitleStylePreset(
            id = ID_HIGH_CONTRAST,
            name = "高对比黑底",
            scale = 1.2,
            positionPercent = 100L,
            colorHex = SUBTITLE_COLOR_WHITE,
            borderSize = 1.5,
            backColorHex = SUBTITLE_BACK_COLOR_SEMI,
        ),
    )
}
