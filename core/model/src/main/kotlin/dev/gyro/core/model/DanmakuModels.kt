package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * Danmaku display modes:
 * - [SCROLL] scrolls right to left
 * - [TOP] fixed centered at the top
 * - [BOTTOM] fixed centered at the bottom (above the subtitle avoidance area)
 */
@Serializable
enum class DanmakuMode {
    SCROLL,
    TOP,
    BOTTOM,
}

/** Single danmaku item model. */
@Serializable
data class DanmakuItem(
    val timeMs: Long,
    val text: String,
    val color: Int = 0xFFFFFF,
    val mode: DanmakuMode = DanmakuMode.SCROLL,
)

/**
 * Dandanplay aggregated danmaku service configuration.
 *
 * - [endpoint] is a compatible service URL entered by the user; empty means unconfigured and no built-in online service is contacted automatically.
 * - [appId] / [appSecret] are open-platform credentials (used only to compute the local SHA256 signature header); the Dandanplay
 * official API requires applying for and filling in your own.
 */
@Serializable
data class DanmakuConfig(
    val endpoint: String = "",
    val appId: String = "",
    val appSecret: String = "",
) {
    val configuredEndpoint: String
        get() = endpoint.trim().removeSuffix("/")

    val isConfigured: Boolean
        get() = configuredEndpoint.isNotEmpty()

    val hasCredentials: Boolean
        get() = appId.isNotBlank() && appSecret.isNotBlank()
}

/** Danmaku visual and filtering preferences (persisted in `UserSettings`). */
@Serializable
data class DanmakuDisplaySettings(
    val alpha: Float = DEFAULT_ALPHA,
    val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
    val speedMultiplier: Float = DEFAULT_SPEED_MULTIPLIER,
    val displayAreaRatio: Float = DEFAULT_DISPLAY_AREA_RATIO,
    val showScroll: Boolean = true,
    val showTop: Boolean = true,
    val showBottom: Boolean = true,
) {
    companion object {
        const val DEFAULT_ALPHA = 0.85f
        const val DEFAULT_FONT_SIZE_SP = 16f
        const val DEFAULT_SPEED_MULTIPLIER = 1.0f
        const val DEFAULT_DISPLAY_AREA_RATIO = 0.50f
        const val BASE_SCROLL_DURATION_MS = 8_500L
        const val BASE_SCROLL_SPEED_DP_PER_SEC = 110f
    }
}

/** Confidence state of danmaku episode matching. */
enum class DanmakuMatchState {
    USER_OVERRIDE,
    AUTO_MATCHED,
    FALLBACK,
}

/** Episode candidate returned by Dandanplay search. */
@Serializable
data class DanmakuEpisodeCandidate(
    val animeId: Long,
    val animeTitle: String,
    val episodeId: Long,
    val episodeTitle: String,
)

/** Episode match result: the chosen candidate, all candidates and the confidence state. */
data class DanmakuMatch(
    val chosen: DanmakuEpisodeCandidate?,
    val candidates: List<DanmakuEpisodeCandidate>,
    val state: DanmakuMatchState,
)

/** Danmaku source kind. */
enum class DanmakuSourceType {
    NONE,
    DANDANPLAY,
    LOCAL_XML,
}

/** Danmaku load result (fail-open: failures surface an observable reason via [errorMessage] instead of throwing). */
data class DanmakuResult(
    val items: List<DanmakuItem>,
    val match: DanmakuMatch? = null,
    val sourceType: DanmakuSourceType = DanmakuSourceType.NONE,
    val sourceLabel: String = "",
    val localXmlUri: String? = null,
    val timeOffsetMs: Long = 0L,
    val errorMessage: String? = null,
)
