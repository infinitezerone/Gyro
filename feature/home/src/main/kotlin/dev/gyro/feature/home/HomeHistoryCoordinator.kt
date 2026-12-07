package dev.gyro.feature.home

import android.net.Uri
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 首页播放历史与最近网络流协调器：负责历史流裁剪、可读权限过滤与记录读写。
 */
class HomeHistoryCoordinator @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
) {
    fun recentNetworkStreams(scope: CoroutineScope): StateFlow<List<PlaybackProgress>> =
        playbackHistoryRepository.recentHistory
            .map { list -> list.filter { it.isNetworkStream } }
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun recentHistory(scope: CoroutineScope): StateFlow<List<PlaybackProgress>> =
        playbackHistoryRepository.recentHistory
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun accessibleHistory(scope: CoroutineScope): StateFlow<List<PlaybackProgress>> =
        combine(
            playbackHistoryRepository.recentHistory,
            mediaRepository.mediaPermission.map { it.snapshot.granted }.distinctUntilChanged(),
            customFolderRepository.savedFolderUris.map { it.isNotEmpty() }.distinctUntilChanged(),
            mediaRepository.observeVideos(),
        ) { history, hasPermission, hasCustomFolders, visibleVideos ->
            filterAccessibleHistory(
                history = history,
                hasMediaPermission = hasPermission,
                hasCustomFolders = hasCustomFolders,
                visibleLibraryUris = visibleVideos?.mapTo(HashSet(visibleVideos.size)) { it.uriString },
            )
        }.stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    fun recordNetworkStream(uri: Uri, httpHeaders: Map<String, String>? = null) {
        val extractedTitle = MediaUrlTitleExtractor.extractFromUrl(uri.toString()).orEmpty()
        playbackHistoryRepository.saveProgress(
            uri = uri,
            positionMs = 0L,
            durationMs = 0L,
            title = extractedTitle,
            httpHeaders = httpHeaders,
        )
    }

    suspend fun deletePlaybackRecord(uri: Uri) {
        playbackHistoryRepository.deleteProgress(uri)
    }

    suspend fun clearPlaybackHistory() {
        playbackHistoryRepository.clearAll()
    }
}
