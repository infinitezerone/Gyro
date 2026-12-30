package dev.gyro.feature.history

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.domain.media.filterAccessibleHistory
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Transient confirmation types emitted after mutating history. */
enum class HistoryNotice {
    PLAYBACK_REMOVED,
    PLAYBACK_CLEARED,
    BROWSER_REMOVED,
    BROWSER_CLEARED,
}

/** 播放历史页的一次性事件：动作结果提示与普通文案提示。 */
sealed interface HistoryUiEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : HistoryUiEvent
    data class ShowMessage(val message: String) : HistoryUiEvent
    data class Notice(val notice: HistoryNotice) : HistoryUiEvent
}

/**
 * 播放历史页独立 ViewModel：负责可读历史过滤、删除与清空历史及收藏操作。
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val browserHistoryRepository: BrowserHistoryRepository,
    mediaRepository: MediaRepository,
    customFolderRepository: CustomFolderRepository,
    favoritesRepository: FavoritesRepository,
    downloadRepository: DownloadRepository,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
) : ViewModel() {

    private val _events = Channel<HistoryUiEvent>(Channel.BUFFERED)
    val events: Flow<HistoryUiEvent> = _events.receiveAsFlow()

    private val _browserSearchQuery = MutableStateFlow("")
    val browserSearchQuery: StateFlow<String> = _browserSearchQuery.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val browserHistory: StateFlow<List<BrowserHistoryEntry>> =
        _browserSearchQuery
            .map { it.trim() }
            .distinctUntilChanged()
            .debounce { query -> if (query.isEmpty()) 0L else 200L }
            .flatMapLatest { trimmed ->
                if (trimmed.isEmpty()) {
                    browserHistoryRepository.observeHistory()
                } else {
                    browserHistoryRepository.searchHistory(trimmed)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val offlineUris: StateFlow<Set<String>> =
        downloadRepository.observeTasks()
            .onStart { emit(emptyList()) }
            .map { tasks ->
                buildSet {
                    for (task in tasks) {
                        val localPath = task.localPath
                        if (task.status == DownloadStatus.COMPLETED && !localPath.isNullOrBlank()) {
                            add(task.remoteUri)
                            runCatching { Uri.fromFile(File(localPath)).toString() }.getOrNull()?.let(::add)
                        }
                    }
                }
            }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptySet(),
            )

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
        viewModelScope.launch {
            playbackHistoryRepository.deleteProgress(uri)
            _events.send(HistoryUiEvent.Notice(HistoryNotice.PLAYBACK_REMOVED))
        }
    }

    fun clearPlaybackHistory() {
        viewModelScope.launch {
            playbackHistoryRepository.clearAll()
            _events.send(HistoryUiEvent.Notice(HistoryNotice.PLAYBACK_CLEARED))
        }
    }

    fun setBrowserSearchQuery(query: String) {
        _browserSearchQuery.value = query
    }

    fun deleteBrowserHistoryItem(url: String) {
        viewModelScope.launch {
            browserHistoryRepository.deleteByUrl(url)
            _events.send(HistoryUiEvent.Notice(HistoryNotice.BROWSER_REMOVED))
        }
    }

    fun clearBrowserHistory() {
        viewModelScope.launch {
            browserHistoryRepository.clearAll()
            _events.send(HistoryUiEvent.Notice(HistoryNotice.BROWSER_CLEARED))
        }
    }

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavorite(
                uri = uri,
                title = title,
                parentId = parentId,
                cachedFolders = favoriteFolders.value,
            )
            _events.send(HistoryUiEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.send(HistoryUiEvent.ActionFeedback(outcome))
        }
    }
}
