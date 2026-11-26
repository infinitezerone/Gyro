package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult

interface OnlineSubtitleRepository {
    suspend fun search(query: String): OnlineSubtitleSearchResult
    suspend fun downloadToCache(item: OnlineSubtitleItem): Uri?
}
