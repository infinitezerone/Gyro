package dev.gyro.feature.home

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.M3uEntry
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.FolderSortOrder
import dev.gyro.feature.home.component.FolderViewMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface HomeUiEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : HomeUiEvent
    data class ShowMessage(val message: String) : HomeUiEvent
}

data class HomeUiState(
    /** Starts as [dev.gyro.core.domain.model.MediaFeedState.Loading]: the library is unknown until the first snapshot. */
    val mediaFeed: dev.gyro.core.domain.model.MediaFeedState =
        dev.gyro.core.domain.model.MediaFeedState.Loading,
    val hasPermission: Boolean = false,
    val isPartialPermission: Boolean = false,
    val isPermissionPermanentlyDenied: Boolean = false,
    val hasCustomFolders: Boolean = false,
    val isLocalAccessResolved: Boolean = true,
    val isRefreshing: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val sortOrder: VideoSortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
    val localFolderViewMode: FolderViewMode = FolderViewMode.GRID,
    val localFolderSortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
    val networkSourceViewMode: NetworkSourceViewMode = NetworkSourceViewMode.GRID,
    val networkSourceSortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
)

/**
 * 首页协调 ViewModel：把本地片库、播放历史、远程流解析分别委托给专用 Coordinator，
 * 自身只负责整合导航作用域状态与跨区事件分发。
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val library: HomeLibraryCoordinator,
    private val history: HomeHistoryCoordinator,
    private val network: HomeNetworkCoordinator,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
    private val favoritesRepository: FavoritesRepository,
) : ViewModel() {

    private val librarySession = library.bind(viewModelScope)
    private val _events = MutableSharedFlow<HomeUiEvent>()

    val events: SharedFlow<HomeUiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<HomeUiState> = librarySession.uiState

    val remoteConnectionStatuses: StateFlow<Map<String, RemoteConnectionStatus>> =
        network.remoteConnectionStatuses
    val isRefreshingRemoteSources: StateFlow<Boolean> = network.isRefreshingRemoteSources
    val isResolvingStream: StateFlow<Boolean> = network.isResolvingStream
    val remoteSources: StateFlow<List<RemoteSource>> = network.remoteSources(viewModelScope)

    val recentNetworkStreams: StateFlow<List<PlaybackProgress>> =
        history.recentNetworkStreams(viewModelScope)
    val recentHistory: StateFlow<List<PlaybackProgress>> =
        history.recentHistory(viewModelScope)
    val accessibleHistory: StateFlow<List<PlaybackProgress>> =
        history.accessibleHistory(viewModelScope)

    /** 收藏夹概览（首页入口卡的「N 个文件夹 · M 项」）。 */
    val favoritesOverview: StateFlow<FavoritesOverview> =
        favoritesRepository.observeOverview()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = FavoritesOverview(0, 0),
            )

    /** 收藏夹里的全部文件夹；收藏时选择目标目录（有子夹才弹选择）。 */
    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt =
        library.beginMediaPermissionRequest(shouldShowRationale, nowElapsedMs)

    fun resolveMediaPermissionRequest(
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome =
        library.resolveMediaPermissionRequest(attempt, rationaleAfter, nowElapsedMs)

    fun onReturnedFromMediaSettings() = library.onReturnedFromMediaSettings()

    fun refreshVideos() = librarySession.refreshVideos()

    fun selectFolder(folder: FolderId?) = librarySession.selectFolder(folder)

    fun setSortOrder(order: VideoSortOrder) = librarySession.setSortOrder(order)

    fun setLocalFolderViewMode(mode: FolderViewMode) {
        viewModelScope.launch { library.setLocalFolderViewMode(mode) }
    }

    fun setLocalFolderSortOrder(order: FolderSortOrder) {
        viewModelScope.launch { library.setLocalFolderSortOrder(order) }
    }

    fun setNetworkSourceViewMode(mode: NetworkSourceViewMode) {
        viewModelScope.launch { library.setNetworkSourceViewMode(mode) }
    }

    fun setNetworkSourceSortOrder(order: NetworkSourceSortOrder) {
        viewModelScope.launch { library.setNetworkSourceSortOrder(order) }
    }

    fun loadMore() = librarySession.loadMore()

    suspend fun playbackQueue(): List<VideoMediaItem> = librarySession.playbackQueue()

    suspend fun playbackQueueFor(folderId: FolderId?): List<VideoMediaItem> =
        librarySession.playbackQueueFor(folderId)

    fun onSearchQueryChange(query: String) = librarySession.onSearchQueryChange(query)

    fun toggleSearch(active: Boolean) = librarySession.toggleSearch(active)

    fun addCustomFolder(treeUri: Uri) {
        viewModelScope.launch { library.addCustomFolder(treeUri) }
    }

    fun hideFolder(folderId: FolderId) {
        viewModelScope.launch { library.hideFolder(folderId) }
    }

    fun deleteVideo(item: VideoMediaItem) {
        viewModelScope.launch {
            mediaItemActions.deleteVideo(item)?.let { outcome ->
                _events.emit(HomeUiEvent.ActionFeedback(outcome))
            }
        }
    }

    fun recordNetworkStream(uri: Uri, httpHeaders: Map<String, String>? = null) =
        history.recordNetworkStream(uri, httpHeaders)

    fun deletePlaybackRecord(uri: Uri) {
        viewModelScope.launch { history.deletePlaybackRecord(uri) }
    }

    fun clearPlaybackHistory() {
        viewModelScope.launch { history.clearPlaybackHistory() }
    }

    fun deleteRemoteSource(id: String) {
        viewModelScope.launch {
            network.deleteRemoteSource(id)
            _events.emit(HomeUiEvent.ShowMessage("服务器已删除"))
        }
    }

    fun refreshRemoteSources(includeLocal: Boolean = true) {
        viewModelScope.launch {
            network.refreshRemoteSources(remoteSources.value, includeLocal = includeLocal)
        }
    }

    fun testRemoteSource(source: RemoteSource) {
        viewModelScope.launch { network.testRemoteSource(source) }
    }

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavorite(
                uri = uri,
                title = title,
                parentId = parentId,
                cachedFolders = favoriteFolders.value,
            )
            _events.emit(HomeUiEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.emit(HomeUiEvent.ActionFeedback(outcome))
        }
    }

    fun openNetworkLink(
        url: String,
        headers: Map<String, String> = emptyMap(),
        favoriteFolderId: String? = null,
        newFolderName: String? = null,
        onPlaySingle: (Uri, Map<String, String>) -> Unit,
        onPlayPlaylist: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
        onDone: () -> Unit = {},
    ) {
        val targetUri = url.toUri()
        if (!StreamUrlParser.isLikelyPlaylistUrl(url)) {
            saveFavoriteLink(url, StreamUrlParser.inferTitleFromUrl(url), favoriteFolderId, newFolderName)
            history.recordNetworkStream(targetUri, headers)
            onDone()
            onPlaySingle(targetUri, headers)
            return
        }
        if (isResolvingStream.value) return
        viewModelScope.launch {
            when (val resolved = network.resolveNetworkLink(url, headers)) {
                null -> Unit
                is ResolvedStreamMedia.Playlist -> {
                    saveFavoritePlaylist(resolved.entries, favoriteFolderId, newFolderName)
                    history.recordNetworkStream(targetUri, headers)
                    onDone()
                    onPlayPlaylist(resolved.items.first(), resolved.items, resolved.firstHeaders)
                }
                is ResolvedStreamMedia.Single -> {
                    saveFavoriteLink(url, StreamUrlParser.inferTitleFromUrl(url), favoriteFolderId, newFolderName)
                    history.recordNetworkStream(resolved.uri, headers)
                    onDone()
                    onPlaySingle(resolved.uri, resolved.headers)
                }
            }
        }
    }

    fun openLocalFileUri(
        uri: Uri,
        displayName: String? = null,
        onPlaySingle: (Uri) -> Unit,
        onPlayPlaylist: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
    ) {
        if (!HomeNetworkCoordinator.isPlaylistFile(uri, displayName)) {
            onPlaySingle(uri)
            return
        }
        viewModelScope.launch {
            when (val resolved = network.resolveLocalFileUri(uri, displayName)) {
                is ResolvedStreamMedia.Playlist ->
                    onPlayPlaylist(resolved.items.first(), resolved.items, resolved.firstHeaders)
                is ResolvedStreamMedia.Single -> onPlaySingle(resolved.uri)
            }
        }
    }

    private fun saveFavoriteLink(
        url: String,
        title: String,
        favoriteFolderId: String?,
        newFolderName: String?,
    ) {
        when {
            !newFolderName.isNullOrBlank() -> addFavoriteToNewFolder(url, title, newFolderName)
            favoriteFolderId != null -> addFavorite(url, title, favoriteFolderId)
        }
    }

    private suspend fun saveFavoritePlaylist(
        entries: List<M3uEntry>,
        favoriteFolderId: String?,
        newFolderName: String?,
    ) {
        val targetFolderId = when {
            !newFolderName.isNullOrBlank() -> favoritesRepository.createFolder(null, newFolderName).id
            favoriteFolderId != null -> favoriteFolderId
            else -> return
        }
        val addedCount = favoritesRepository.addItems(targetFolderId, entries.map { it.url to it.title })
        val folderTitle = newFolderName?.takeIf { it.isNotBlank() }
            ?: favoriteFolders.value.firstOrNull { it.id == targetFolderId }?.title
            ?: favoritesRepository.getNode(targetFolderId)?.title
            ?: "合集"
        _events.emit(HomeUiEvent.ShowMessage("已加入「${folderTitle}」（${addedCount} 项）"))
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
