package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * 弹幕显示模式：
 * - [SCROLL] 自右向左滚动
 * - [TOP] 顶部居中固定
 * - [BOTTOM] 底部居中固定（字幕避让区上方）
 */
@Serializable
enum class DanmakuMode {
    SCROLL,
    TOP,
    BOTTOM,
}

/**
 * 单条弹幕数据模型。
 */
@Serializable
data class DanmakuItem(
    val timeMs: Long,
    val text: String,
    val color: Int = 0xFFFFFF,
    val mode: DanmakuMode = DanmakuMode.SCROLL,
)

/**
 * 弹弹play 聚合弹幕服务配置。
 *
 * - [endpoint] 留空时回退至 [DEFAULT_ENDPOINT]，支持自定义代理或兼容端点（如 `danmu_api`）。
 * - [appId] / [appSecret] 为可选开放平台凭据（仅用于本地计算 SHA256 签名请求头）。
 */
@Serializable
data class DanmakuConfig(
    val endpoint: String = "",
    val appId: String = "",
    val appSecret: String = "",
) {
    val effectiveEndpoint: String
        get() = endpoint.trim().ifBlank { DEFAULT_ENDPOINT }.removeSuffix("/")

    val hasCredentials: Boolean
        get() = appId.isNotBlank() && appSecret.isNotBlank()

    companion object {
        const val DEFAULT_ENDPOINT = "https://api.dandanplay.net"
    }
}

/**
 * 弹幕视觉与过滤偏好（持久化在 `UserSettings` 中）。
 */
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
        const val DEFAULT_DISPLAY_AREA_RATIO = 0.75f
        const val BASE_SCROLL_DURATION_MS = 8_500L
    }
}

/**
 * 弹幕分集匹配置信状态。
 */
enum class DanmakuMatchState {
    USER_OVERRIDE,
    AUTO_MATCHED,
    FALLBACK,
}

/**
 * 弹弹play 搜索返回的分集候选条目。
 */
@Serializable
data class DanmakuEpisodeCandidate(
    val animeId: Long,
    val animeTitle: String,
    val episodeId: Long,
    val episodeTitle: String,
)

/**
 * 分集匹配结果：包含实际采用候选、全部候选及置信状态。
 */
data class DanmakuMatch(
    val chosen: DanmakuEpisodeCandidate?,
    val candidates: List<DanmakuEpisodeCandidate>,
    val state: DanmakuMatchState,
)

/**
 * 弹幕来源类型。
 */
enum class DanmakuSourceType {
    NONE,
    DANDANPLAY,
    LOCAL_XML,
}

/**
 * 弹幕加载结果（Fail-Open：失败时通过 [errorMessage] 透出可观测原因，不抛未捕获异常）。
 */
data class DanmakuResult(
    val items: List<DanmakuItem>,
    val match: DanmakuMatch? = null,
    val sourceType: DanmakuSourceType = DanmakuSourceType.NONE,
    val sourceLabel: String = "",
    val localXmlUri: String? = null,
    val timeOffsetMs: Long = 0L,
    val errorMessage: String? = null,
)
