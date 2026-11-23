package dev.gyro.feature.home

import android.content.IntentSender
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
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
) : ViewModel() {

    private val _query = MutableStateFlow(MediaFeedQuery())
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

    val uiState: StateFlow<HomeUiState> = combine(
        observeMediaFeedUseCase(_query),
        _query,
        _isSearching,
    ) { feed, query, isSearching ->
        HomeUiState(
            mediaFeed = feed,
            hasPermission = query.hasPermission,
            searchQuery = query.searchQuery,
            isSearching = isSearching,
            sortOrder = query.sortOrder,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    fun onPermissionResult(granted: Boolean) {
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

    /** Asks for one more page of the filtered result. No-op beyond [MAX_LOADED_PAGES]. */
    fun loadMore() {
        _query.update { query ->
            if (query.loadedPages >= MAX_LOADED_PAGES) query
            else query.copy(loadedPages = query.loadedPages + 1)
        }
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

    fun recordNetworkStream(uri: Uri) {
        playbackHistoryRepository.saveProgress(
            uri = uri,
            positionMs = 0L,
            durationMs = 0L,
            title = "",
        )
    }

    fun deletePlaybackRecord(uri: Uri) {
        viewModelScope.launch {
            playbackHistoryRepository.deleteProgress(uri)
        }
    }

    fun deleteRemoteSource(id: String) {
        viewModelScope.launch {
            deleteRemoteSourceUseCase(id)
            _events.emit(HomeUiEvent.ShowMessage("来源已删除"))
        }
    }

    /** 收藏内容到指定文件夹（null = 收藏夹根目录）。 */
    fun addFavorite(uri: String, title: String, parentId: String?) {
        viewModelScope.launch {
            addFavoriteUseCase(uri, title, parentId)
            _events.emit(HomeUiEvent.ShowMessage("已加入收藏夹"))
        }
    }

    /** 先在收藏夹根目录建一个新文件夹，再把内容收进去（收藏目标弹层的「＋新建文件夹」）。 */
    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val folder = createFavoriteFolderUseCase(null, folderName)
            addFavoriteUseCase(uri, title, folder.id)
            _events.emit(HomeUiEvent.ShowMessage("已加入收藏夹"))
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

    private companion object {
        /**
         * Upper bound on how far "load more" can go. A library larger than this is still reachable
         * through search or a folder, and an unbounded page count would let a stuck scroll listener
         * keep appending rows forever.
         */
        const val MAX_LOADED_PAGES = 50
    }
}
