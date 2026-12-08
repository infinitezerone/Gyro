package dev.gyro.feature.history

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.domain.media.filterAccessibleHistory
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 播放历史页的一次性事件：动作结果提示与普通文案提示。 */
sealed interface HistoryUiEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : HistoryUiEvent
    data class ShowMessage(val message: String) : HistoryUiEvent
}

/**
 * 播放历史页独立 ViewModel：负责可读历史过滤、删除与清空历史及收藏操作。
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    mediaRepository: MediaRepository,
    customFolderRepository: CustomFolderRepository,
    favoritesRepository: FavoritesRepository,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
) : ViewModel() {

    private val _events = MutableSharedFlow<HistoryUiEvent>()
    val events: SharedFlow<HistoryUiEvent> = _events.asSharedFlow()

    val recentHistory: StateFlow<List<PlaybackProgress>> =
        playbackHistoryRepository.recentHistory
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val accessibleHistory: StateFlow<List<PlaybackProgress>> =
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
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val libraryVideos: StateFlow<List<VideoMediaItem>> =
        mediaRepository.observeVideos()
            .map { it.orEmpty() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun deletePlaybackRecord(uri: Uri) {
        viewModelScope.launch { playbackHistoryRepository.deleteProgress(uri) }
    }

    fun clearPlaybackHistory() {
        viewModelScope.launch { playbackHistoryRepository.clearAll() }
    }

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavorite(
                uri = uri,
                title = title,
                parentId = parentId,
                cachedFolders = favoriteFolders.value,
            )
            _events.emit(HistoryUiEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.emit(HistoryUiEvent.ActionFeedback(outcome))
        }
    }
}
