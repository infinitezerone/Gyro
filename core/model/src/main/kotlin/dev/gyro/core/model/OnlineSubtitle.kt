package dev.gyro.core.model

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
    data class Success(val items: List<OnlineSubtitleItem>) : OnlineSubtitleSearchResult
    data class Error(val message: String) : OnlineSubtitleSearchResult
}
