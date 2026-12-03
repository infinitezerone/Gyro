package dev.gyro.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class OnlineSubtitleSourceId(
    val key: String,
    val displayName: String,
    val requiresApiKey: Boolean = true,
    val supportsKeywordSearch: Boolean = true,
) {
    THUNDER("thunder", "迅雷字幕", requiresApiKey = false, supportsKeywordSearch = false),
    OPENSUBTITLES("opensubtitles", "OpenSubtitles", requiresApiKey = true),
    ASSRT("assrt", "ASSRT", requiresApiKey = true);

    fun isEnabled(config: OnlineSubtitleSourceConfig?): Boolean = if (!requiresApiKey) {
        config?.enabled ?: true
    } else {
        config?.enabled == true && config.apiKey.isNotBlank()
    }

    companion object {
        fun fromKey(key: String): OnlineSubtitleSourceId? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

data class VideoFingerprint(
    val fileSizeBytes: Long,
    val openSubtitlesHash: String? = null,
    val thunderCid: String? = null,
)

@Serializable
data class OnlineSubtitleSourceConfig(
    val enabled: Boolean = false,
    val apiKey: String = "",
)

@Serializable
data class CustomOnlineSubtitleSource(
    val id: String,
    val name: String,
    val searchUrlTemplate: String,
    val apiKey: String = "",
    val enabled: Boolean = true,
)

data class OnlineSubtitleSourceStatus(
    val sourceId: String,
    val sourceName: String,
    val resultCount: Int,
    val errorMessage: String? = null,
)

data class OnlineSubtitleItem(
    val id: String,
    val title: String,
    val fileName: String,
    val extension: String,
    val languages: List<String>,
    val downloadUrl: String,
    val sourceName: String,
    val durationMs: Long = 0L,
    val score: Double = 0.0,
    val isHashMatch: Boolean = false,
)

sealed interface OnlineSubtitleSearchResult {
    data class Success(
        val items: List<OnlineSubtitleItem>,
        val sourceStatuses: List<OnlineSubtitleSourceStatus> = emptyList(),
        val usedKeywordSearch: Boolean = true,
    ) : OnlineSubtitleSearchResult

    data class Error(val message: String) : OnlineSubtitleSearchResult

    data object NoEnabledSources : OnlineSubtitleSearchResult
}
