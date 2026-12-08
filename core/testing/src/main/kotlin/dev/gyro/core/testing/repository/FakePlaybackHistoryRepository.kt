package dev.gyro.core.testing.repository

import android.net.Uri
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.model.CustomHttpHeaders
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class FakePlaybackHistoryRepository : PlaybackHistoryRepository {
    private val storage = mutableMapOf<String, PlaybackProgress>()
    private val _flow = MutableStateFlow<List<PlaybackProgress>>(emptyList())

    override val progressMap: Flow<Map<String, PlaybackProgress>> =
        _flow.map { list -> list.associateBy { it.uriString } }

    override val recentHistory: Flow<List<PlaybackProgress>> = _flow

    override fun saveProgress(
        uri: Uri,
        positionMs: Long,
        durationMs: Long,
        title: String,
        perFileState: PerFilePlaybackState?,
        videoWidth: Int,
        videoHeight: Int,
        isHdr: Boolean,
        httpHeaders: Map<String, String>?,
    ) {
        val previous = storage[uri.toString()]
        val hasDims = videoWidth > 0 && videoHeight > 0
        val effectiveWidth = if (hasDims) videoWidth else (previous?.videoWidth ?: 0)
        val effectiveHeight = if (hasDims) videoHeight else (previous?.videoHeight ?: 0)
        val effectiveIsHdr = if (hasDims) isHdr else (previous?.isHdr ?: isHdr)
        val effectiveHeadersRaw = httpHeaders?.let(CustomHttpHeaders::serialize)
            ?: previous?.httpHeadersRaw.orEmpty()
        val item = PlaybackProgress(
            uriString = uri.toString(),
            positionMs = positionMs,
            durationMs = durationMs,
            lastPlayedTimestamp = System.currentTimeMillis(),
            title = title,
            videoWidth = effectiveWidth,
            videoHeight = effectiveHeight,
            isHdr = effectiveIsHdr,
            perFileState = perFileState,
            httpHeadersRaw = effectiveHeadersRaw,
        )
        storage[uri.toString()] = item
        _flow.value = storage.values.sortedByDescending { it.lastPlayedTimestamp }
    }

    override suspend fun getProgress(uri: Uri): PlaybackProgress? = storage[uri.toString()]

    override suspend fun deleteProgress(uri: Uri) {
        storage.remove(uri.toString())
        _flow.value = storage.values.sortedByDescending { it.lastPlayedTimestamp }
    }
}
