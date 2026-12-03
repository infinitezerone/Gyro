package dev.gyro.core.network.subtitle

import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSourceId
import java.io.File

interface OnlineSubtitleProvider {
    val id: OnlineSubtitleSourceId
    val name: String
        get() = id.displayName
    val requiresApiKey: Boolean
        get() = true

    suspend fun search(query: String, apiKey: String = ""): List<OnlineSubtitleItem>
    suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String = ""): Boolean
    suspend fun download(
        item: OnlineSubtitleItem,
        targetFile: File,
        apiKey: String = "",
        episodeHint: Int? = null,
    ): Boolean = download(item, targetFile, apiKey)
}
