package dev.gyro.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class OnlineSubtitleSourceId(val key: String, val displayName: String) {
    OPENSUBTITLES("opensubtitles", "OpenSubtitles"),
    ASSRT("assrt", "ASSRT");

    companion object {
        fun fromKey(key: String): OnlineSubtitleSourceId? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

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
)

sealed interface OnlineSubtitleSearchResult {
    data class Success(
        val items: List<OnlineSubtitleItem>,
        val sourceStatuses: List<OnlineSubtitleSourceStatus> = emptyList(),
    ) : OnlineSubtitleSearchResult

    data class Error(val message: String) : OnlineSubtitleSearchResult

    data object NoEnabledSources : OnlineSubtitleSearchResult
}
