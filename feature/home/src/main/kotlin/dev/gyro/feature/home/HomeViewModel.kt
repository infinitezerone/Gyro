package dev.gyro.feature.home

import android.content.IntentSender
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.AddFavoriteUseCase
import dev.gyro.core.domain.usecase.CreateFavoriteFolderUseCase
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.ObserveFavoritesAllUseCase
import dev.gyro.core.domain.usecase.ObserveFavoritesOverviewUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.domain.usecase.ObserveRemoteSourcesUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface HomeUiEvent {
    data class RequestDeleteConsent(val intentSender: IntentSender) : HomeUiEvent
    data class ShowMessage(val message: String) : HomeUiEvent
}

data class HomeUiState(
    /** Starts as [MediaFeedState.Loading]: the library is unknown until the first snapshot. */
    val mediaFeed: MediaFeedState = MediaFeedState.Loading,
    val hasPermission: Boolean = false,
    val isPartialPermission: Boolean = false,
    val hasCustomFolders: Boolean = false,
    val isRefreshing: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val sortOrder: VideoSortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    observeRemoteSources: ObserveRemoteSourcesUseCase,
    observeFavoritesOverview: ObserveFavoritesOverviewUseCase,
    observeAllFavorites: ObserveFavoritesAllUseCase,
    private val addFavoriteUseCase: AddFavoriteUseCase,
    private val createFavoriteFolderUseCase: CreateFavoriteFolderUseCase,
    private val deleteRemoteSourceUseCase: DeleteRemoteSourceUseCase,
    private val settingsRepository: SettingsRepository,
    remoteConnectionStatusStore: RemoteConnectionStatusStore = RemoteConnectionStatusStore(),
) : ViewModel() {

    val remoteConnectionStatuses: StateFlow<Map<String, RemoteConnectionStatus>> =
        remoteConnectionStatusStore.statuses

    private val _query = MutableStateFlow(MediaFeedQuery())

    init {
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.hiddenFolders }
                .distinctUntilChanged()
                .collect { hidden ->
                    _query.update { it.copy(hiddenFolders = hidden) }
                }
        }
    }
    private val _isSearching = MutableStateFlow(false)
    private val _events = MutableSharedFlow<HomeUiEvent>()

    val events: SharedFlow<HomeUiEvent> = _events.asSharedFlow()

    val recentNetworkStreams: StateFlow<List<PlaybackProgress>> =
        playbackHistoryRepository.recentHistory
            .map { list -> list.filter { it.isNetworkStream } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    /**
     * 全量播放历史（本地 + 远程 + 网络流），按最近观看排序。
     * 「最近」Tab 的列表，与「继续观看」合并流的远程部分都来自这里。
     */
    val recentHistory: StateFlow<List<PlaybackProgress>> =
        playbackHistoryRepository.recentHistory
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    /** 按当前本地访问权限与可见片库过滤后的播放历史（不删库，重新授权后自动恢复）。 */
    val accessibleHistory: StateFlow<List<PlaybackProgress>> = combine(
        playbackHistoryRepository.recentHistory,
        _query.map { it.hasPermission }.distinctUntilChanged(),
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

    /** 收藏夹概览（首页入口卡的「N 个文件夹 · M 项」）。 */
    val favoritesOverview: StateFlow<FavoritesOverview> =
        observeFavoritesOverview()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = FavoritesOverview(0, 0),
            )

    /** 收藏夹里的全部文件夹；收藏时选择目标目录（有子夹才弹选择）。 */
    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        observeAllFavorites()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    /** 远程来源（SMB / WebDAV）列表，「网络位置」分组的数据源。 */
    val remoteSources: StateFlow<List<RemoteSource>> =
        observeRemoteSources()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    private val _isPartialPermission = MutableStateFlow(false)

    val uiState: StateFlow<HomeUiState> = combine(
        combine(
            observeMediaFeedUseCase(_query),
            _query,
            _isSearching,
            _isPartialPermission,
            customFolderRepository.savedFolderUris.map { it.isNotEmpty() },
        ) { feed, query, isSearching, isPartial, hasCustomFolders ->
            HomeUiState(
                mediaFeed = feed,
                hasPermission = query.hasPermission,
                isPartialPermission = isPartial,
                hasCustomFolders = hasCustomFolders,
                searchQuery = query.searchQuery,
                isSearching = isSearching,
                sortOrder = query.sortOrder,
            )
        },
        mediaRepository.observeIsSyncing(),
    ) { state, isSyncing ->
        state.copy(isRefreshing = isSyncing)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    fun onPermissionResult(granted: Boolean, isPartial: Boolean = false) {
        _isPartialPermission.value = isPartial
        _query.update { it.copy(hasPermission = granted) }
    }

    fun refreshVideos() {
        _query.update { it.copy(refreshVersion = it.refreshVersion + 1) }
    }

    fun selectFolder(folder: String?) {
        // A different filter means a different result set: start again from the first page.
        _query.update { it.copy(selectedFolder = folder, loadedPages = 1) }
    }

    fun setSortOrder(order: VideoSortOrder) {
        _query.update { it.copy(sortOrder = order, loadedPages = 1) }
    }

    /**
     * Asks for one more window of the filtered result.
     *
     * No cap here on purpose: the list only asks while [MediaFeedState.Ready.hasMore] is true, and
     * that flips to false once the window covers [MediaFeedState.Ready.totalCount]. A silent page
     * ceiling would hide the tail of a large library instead.
     */
    fun loadMore() {
        _query.update { it.copy(loadedPages = it.loadedPages + 1) }
    }

    /**
     * The full filtered result, used as the playback queue.
     *
     * The rendered list is a window, so handing it to the player would stop "next" at the last loaded
     * row. The window size is already known as `totalCount`, so the queue is one query bounded by it.
     */
    suspend fun playbackQueue(): List<VideoMediaItem> {
        val query = _query.value
        val folders = (uiState.value.mediaFeed as? MediaFeedState.Ready)?.folders.orEmpty()
        val folder = query.selectedFolder?.takeIf { it in folders }
        return mediaRepository.getFiltered(
            folder = folder,
            search = query.searchQuery,
            sort = query.sortOrder.toMediaSort(),
            limit = (uiState.value.mediaFeed as? MediaFeedState.Ready)?.totalCount ?: -1,
            includeMediaStore = query.hasPermission,
        )
    }

    fun deleteVideo(item: VideoMediaItem) {
        viewModelScope.launch {
            val uri = runCatching { item.uriString.toUri() }.getOrNull() ?: return@launch
            when (val result = mediaRepository.deleteVideo(uri)) {
                is MediaDeleteResult.Deleted -> {
                    _events.emit(HomeUiEvent.ShowMessage("已删除 \"${item.displayName}\""))
                }
                is MediaDeleteResult.RequiresIntentSender -> {
                    _events.emit(HomeUiEvent.RequestDeleteConsent(result.intentSender))
                }
                is MediaDeleteResult.Failed -> {
                    _events.emit(HomeUiEvent.ShowMessage(result.message ?: "删除失败"))
                }
            }
        }
    }

    fun onSearchQueryChange(query: String) {
        _query.update { it.copy(searchQuery = query, loadedPages = 1) }
    }

    fun toggleSearch(active: Boolean) {
        _isSearching.value = active
        if (!active) {
            _query.update { it.copy(searchQuery = "") }
        }
    }

    fun addCustomFolder(treeUri: Uri) {
        viewModelScope.launch {
            customFolderRepository.addFolder(treeUri)
        }
    }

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

    fun deletePlaybackRecord(uri: Uri) {
        viewModelScope.launch {
            playbackHistoryRepository.deleteProgress(uri)
        }
    }

    fun clearPlaybackHistory() {
        viewModelScope.launch {
            playbackHistoryRepository.clearAll()
        }
    }

    fun hideFolder(folderName: String) {
        viewModelScope.launch {
            settingsRepository.hideFolder(folderName)
        }
    }

    fun deleteRemoteSource(id: String) {
        viewModelScope.launch {
            deleteRemoteSourceUseCase(id)
            _events.emit(HomeUiEvent.ShowMessage("服务器已删除"))
        }
    }

    /** 收藏内容到指定文件夹（null = 收藏夹根目录）。 */
    fun addFavorite(uri: String, title: String, parentId: String?) {
        viewModelScope.launch {
            addFavoriteUseCase(uri, title, parentId)
            _events.emit(HomeUiEvent.ShowMessage("已加入合集"))
        }
    }

    /** 先在收藏夹根目录建一个新文件夹，再把内容收进去（收藏目标弹层的「＋新建文件夹」）。 */
    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val folder = createFavoriteFolderUseCase(null, folderName)
            addFavoriteUseCase(uri, title, folder.id)
            _events.emit(HomeUiEvent.ShowMessage("已加入合集"))
        }
    }

    fun resetProgressAndPlay(
        uri: Uri,
        isNetworkStream: Boolean = false,
        title: String = "",
        durationMs: Long = 0L,
        onReady: () -> Unit,
    ) {
        viewModelScope.launch {
            if (isNetworkStream) {
                playbackHistoryRepository.saveProgress(
                    uri = uri,
                    positionMs = 0L,
                    durationMs = durationMs,
                    title = title,
                )
            } else {
                playbackHistoryRepository.deleteProgress(uri)
            }
            onReady()
        }
    }

    private fun VideoSortOrder.toMediaSort(): MediaSort = when (this) {
        VideoSortOrder.DATE_MODIFIED_DESC -> MediaSort.DATE_MODIFIED_DESC
        VideoSortOrder.DATE_MODIFIED_ASC -> MediaSort.DATE_MODIFIED_ASC
        VideoSortOrder.NAME_ASC -> MediaSort.NAME_ASC
        VideoSortOrder.NAME_DESC -> MediaSort.NAME_DESC
        VideoSortOrder.SIZE_DESC -> MediaSort.SIZE_DESC
        VideoSortOrder.SIZE_ASC -> MediaSort.SIZE_ASC
        VideoSortOrder.DURATION_DESC -> MediaSort.DURATION_DESC
        VideoSortOrder.DURATION_ASC -> MediaSort.DURATION_ASC
    }
}

internal fun filterAccessibleHistory(
    history: List<PlaybackProgress>,
    hasMediaPermission: Boolean,
    hasCustomFolders: Boolean,
    visibleLibraryUris: Set<String>?,
): List<PlaybackProgress> = history.filter { record ->
    if (record.isRemotePlayback) return@filter true
    val uri = record.uriString
    when {
        uri.startsWith("content://media/", ignoreCase = true) ->
            hasMediaPermission && (visibleLibraryUris == null || uri in visibleLibraryUris)
        uri.startsWith("content://", ignoreCase = true) -> {
            val isPersistentTree = uri.contains("/tree/", ignoreCase = true)
            isPersistentTree && hasCustomFolders && (visibleLibraryUris == null || uri in visibleLibraryUris)
        }
        else -> hasCustomFolders && (visibleLibraryUris == null || uri in visibleLibraryUris)
    }
}
