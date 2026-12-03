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
    suspend fun downloadToCache(item: OnlineSubtitleItem): Uri?
    suspend fun downloadToCache(item: OnlineSubtitleItem, mediaTitle: String?): Uri? = downloadToCache(item)
}
