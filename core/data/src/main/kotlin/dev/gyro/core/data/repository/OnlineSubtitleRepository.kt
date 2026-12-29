package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult

interface OnlineSubtitleRepository {
    suspend fun search(query: String): OnlineSubtitleSearchResult
    suspend fun search(query: String, mediaTitle: String?): OnlineSubtitleSearchResult = search(query)
    suspend fun search(
        query: String,
        mediaTitle: String?,
        mediaUri: String?,
    ): OnlineSubtitleSearchResult = search(query, mediaTitle)

    suspend fun search(
        query: String,
        mediaTitle: String?,
        mediaUri: String?,
        mediaDurationMs: Long = 0L,
        httpHeadersRaw: String? = null,
    ): OnlineSubtitleSearchResult = search(query, mediaTitle, mediaUri)
    suspend fun downloadToCache(item: OnlineSubtitleItem): Uri?
    suspend fun downloadToCache(item: OnlineSubtitleItem, mediaTitle: String?): Uri? = downloadToCache(item)
    suspend fun downloadToCacheResult(item: OnlineSubtitleItem, mediaTitle: String? = null): Result<Uri> =
        downloadToCache(item, mediaTitle)?.let { Result.success(it) }
            ?: Result.failure(java.io.IOException("Download failed"))
    suspend fun testBuiltInSource(sourceId: dev.gyro.core.model.OnlineSubtitleSourceId, apiKey: String): Result<Unit> =
        Result.success(Unit)
}
