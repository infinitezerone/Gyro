package dev.gyro.core.network.subtitle

import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.VideoFingerprint
import java.io.File

interface OnlineSubtitleProvider {
    val id: OnlineSubtitleSourceId
    val name: String
        get() = id.displayName
    val requiresApiKey: Boolean
        get() = true
    val supportsKeywordSearch: Boolean
        get() = id.supportsKeywordSearch

    suspend fun search(query: String, apiKey: String = ""): List<OnlineSubtitleItem>
    suspend fun search(
        query: String,
        apiKey: String = "",
        fingerprint: VideoFingerprint? = null,
    ): List<OnlineSubtitleItem> = search(query, apiKey)

    suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String = ""): Boolean
    suspend fun download(
        item: OnlineSubtitleItem,
        targetFile: File,
        apiKey: String = "",
        episodeHint: Int? = null,
    ): Boolean = download(item, targetFile, apiKey)
}
