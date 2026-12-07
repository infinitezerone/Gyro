package dev.gyro.feature.home

import android.content.IntentSender
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.M3uEntry
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.FolderSortOrder
import dev.gyro.feature.home.component.FolderViewMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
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

@HiltViewModel
class HomeViewModel @Inject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    remoteSourceRepository: RemoteSourceRepository,
    private val favoritesRepository: FavoritesRepository,
    private val deleteRemoteSourceUseCase: DeleteRemoteSourceUseCase,
    private val testRemoteSourceUseCase: TestRemoteSourceUseCase,
    private val settingsRepository: SettingsRepository,
    private val m3uImportRepository: M3uImportRepository,
    remoteConnectionStatusStore: RemoteConnectionStatusStore = RemoteConnectionStatusStore(),
) : ViewModel() {

    val remoteConnectionStatuses: StateFlow<Map<String, RemoteConnectionStatus>> =
        remoteConnectionStatusStore.statuses

    private val _isRefreshingRemoteSources = MutableStateFlow(false)
    val isRefreshingRemoteSources: StateFlow<Boolean> = _isRefreshingRemoteSources.asStateFlow()

    private val _isResolvingStream = MutableStateFlow(false)
    val isResolvingStream: StateFlow<Boolean> = _isResolvingStream.asStateFlow()

    private val queryState = MediaFeedQueryState(
        scope = viewModelScope,
        settingsRepository = settingsRepository,
        mediaPermission = mediaRepository.mediaPermission,
        started = SharingStarted.WhileSubscribed(5_000),
    )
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

    /** 远程来源（SMB / WebDAV）列表，「网络位置」分组的数据源。 */
    val remoteSources: StateFlow<List<RemoteSource>> =
        remoteSourceRepository.observeSources()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    private data class HomeTabDisplayPrefs(
        val localFolderViewMode: FolderViewMode = FolderViewMode.GRID,
        val localFolderSortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
        val networkSourceViewMode: NetworkSourceViewMode = NetworkSourceViewMode.GRID,
        val networkSourceSortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
    )

    private fun dev.gyro.core.model.UserSettings?.toTabDisplayPrefs(): HomeTabDisplayPrefs =
        HomeTabDisplayPrefs(
            localFolderViewMode = FolderViewMode.fromSettingsValue(
                this?.localFolderViewMode.orEmpty(),
                FolderViewMode.GRID,
            ),
            localFolderSortOrder = FolderSortOrder.fromSettingsValue(this?.localFolderSortOrder.orEmpty()),
            networkSourceViewMode = NetworkSourceViewMode.fromSettingsValue(this?.networkSourceViewMode.orEmpty()),
            networkSourceSortOrder = NetworkSourceSortOrder.fromSettingsValue(this?.networkSourceSortOrder.orEmpty()),
        )

    private val tabDisplayPrefs = settingsRepository.settings
        .map { it.toTabDisplayPrefs() }
        .distinctUntilChanged()

    val uiState: StateFlow<HomeUiState> = combine(
        combine(
            observeMediaFeedUseCase(queryState.flow),
            queryState.flow,
            _isSearching,
            customFolderRepository.savedFolderUris.map { it.isNotEmpty() },
        ) { feed, query, isSearching, hasCustomFolders ->
            HomeUiState(
                mediaFeed = feed,
                hasCustomFolders = hasCustomFolders,
                searchQuery = query.searchQuery,
                isSearching = isSearching,
                sortOrder = query.sortOrder,
            )
        },
        // 权限是 repo 层的应用级状态（SSOT），这里直接投影到 UI 状态
        mediaRepository.mediaPermission,
        mediaRepository.observeIsSyncing(),
        tabDisplayPrefs,
    ) { state, permission, isSyncing, displayPrefs ->
        state.copy(
            hasPermission = permission.snapshot.granted,
            isPartialPermission = permission.snapshot.isPartial,
            isPermissionPermanentlyDenied = permission.isPermanentlyDenied,
            isLocalAccessResolved = true,
            isRefreshing = isSyncing,
            localFolderViewMode = displayPrefs.localFolderViewMode,
            localFolderSortOrder = displayPrefs.localFolderSortOrder,
            networkSourceViewMode = displayPrefs.networkSourceViewMode,
            networkSourceSortOrder = displayPrefs.networkSourceSortOrder,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = mediaRepository.mediaPermission.value.let { initialPermission ->
            val initialPrefs = settingsRepository.currentSettings.toTabDisplayPrefs()
            HomeUiState(
                hasPermission = initialPermission.snapshot.granted,
                isPartialPermission = initialPermission.snapshot.isPartial,
                isPermissionPermanentlyDenied = initialPermission.isPermanentlyDenied,
                isLocalAccessResolved = false,
                localFolderViewMode = initialPrefs.localFolderViewMode,
                localFolderSortOrder = initialPrefs.localFolderSortOrder,
                networkSourceViewMode = initialPrefs.networkSourceViewMode,
                networkSourceSortOrder = initialPrefs.networkSourceSortOrder,
            )
        },
    )

    fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt =
        mediaRepository.beginMediaPermissionRequest(shouldShowRationale, nowElapsedMs)

    fun resolveMediaPermissionRequest(
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome =
        mediaRepository.resolveMediaPermissionRequest(attempt, rationaleAfter, nowElapsedMs)

    fun onReturnedFromMediaSettings() {
        mediaRepository.refreshMediaPermission(forceRescanIfGranted = true)
    }

    fun refreshVideos() {
        queryState.refresh()
    }

    fun selectFolder(folder: String?) {
        // A different filter means a different result set: start again from the first page.
        queryState.selectFolder(folder)
    }

    fun setSortOrder(order: VideoSortOrder) {
        queryState.setSortOrder(order)
    }

    fun setLocalFolderViewMode(mode: FolderViewMode) {
        viewModelScope.launch {
            settingsRepository.setLocalFolderViewMode(mode.toSettingsValue())
        }
    }

    fun setLocalFolderSortOrder(order: FolderSortOrder) {
        viewModelScope.launch {
            settingsRepository.setLocalFolderSortOrder(order.toSettingsValue())
        }
    }

    fun setNetworkSourceViewMode(mode: NetworkSourceViewMode) {
        viewModelScope.launch {
            settingsRepository.setNetworkSourceViewMode(mode.toSettingsValue())
        }
    }

    fun setNetworkSourceSortOrder(order: NetworkSourceSortOrder) {
        viewModelScope.launch {
            settingsRepository.setNetworkSourceSortOrder(order.toSettingsValue())
        }
    }

    /**
     * Asks for one more window of the filtered result.
     *
     * No cap here on purpose: the list only asks while [MediaFeedState.Ready.hasMore] is true, and
     * that flips to false once the window covers [MediaFeedState.Ready.totalCount]. A silent page
     * ceiling would hide the tail of a large library instead.
     */
    fun loadMore() {
        queryState.loadMore()
    }

    /**
     * The full filtered result, used as the playback queue.
     *
     * The rendered list is a window, so handing it to the player would stop "next" at the last loaded
     * row. The window size is already known as `totalCount`, so the queue is one query bounded by it.
     */
    suspend fun playbackQueue(): List<VideoMediaItem> {
        val query = queryState.current
        val folders = (uiState.value.mediaFeed as? MediaFeedState.Ready)?.folders.orEmpty()
        val folder = query.selectedFolder?.takeIf { it in folders }
        val hiddenFolders = if (folder == null) {
            settingsRepository.settings.first().hiddenFolders
        } else {
            emptySet()
        }
        val limit = if (hiddenFolders.isNotEmpty()) {
            -1
        } else {
            (uiState.value.mediaFeed as? MediaFeedState.Ready)?.totalCount ?: -1
        }
        val result = mediaRepository.getFiltered(
            folder = folder,
            search = query.searchQuery,
            sort = query.sortOrder.toMediaSort(),
            limit = limit,
        )
        return if (hiddenFolders.isNotEmpty()) {
            result.filterNot { it.folderId in hiddenFolders }
        } else {
            result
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
        queryState.setSearchQuery(query)
    }

    fun toggleSearch(active: Boolean) {
        _isSearching.value = active
        if (!active) {
            queryState.setSearchQuery("", resetPages = false)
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

    fun hideFolder(folderId: String) {
        viewModelScope.launch {
            settingsRepository.hideFolder(folderId)
        }
    }

    fun deleteRemoteSource(id: String) {
        viewModelScope.launch {
            deleteRemoteSourceUseCase(id)
            _events.emit(HomeUiEvent.ShowMessage("服务器已删除"))
        }
    }

    /** 并发检测已保存远程服务器的连通性，结果会由 TestRemoteSourceUseCase 写入 RemoteConnectionStatusStore。 */
    fun refreshRemoteSources(includeLocal: Boolean = true) {
        if (_isRefreshingRemoteSources.value) return
        val targets = remoteSources.value.filter { includeLocal || !it.isLocalAddress }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            _isRefreshingRemoteSources.value = true
            try {
                supervisorScope {
                    targets.map { source ->
                        async {
                            try {
                                testRemoteSourceUseCase(source, preserveExistingPassword = true)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                // 状态已由 TestRemoteSourceUseCase 写入 statusStore
                            }
                        }
                    }.awaitAll()
                }
            } finally {
                _isRefreshingRemoteSources.value = false
            }
        }
    }

    /** 检测单台远程服务器的连通性。 */
    fun testRemoteSource(source: RemoteSource) {
        viewModelScope.launch {
            try {
                testRemoteSourceUseCase(source, preserveExistingPassword = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 状态已由 TestRemoteSourceUseCase 写入 statusStore
            }
        }
    }

    /** 收藏内容到指定合集。 */
    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            favoritesRepository.addItem(parentId = parentId, targetUri = uri, title = title)
            val folderTitle = favoriteFolders.value.firstOrNull { it.id == parentId }?.title
                ?: favoritesRepository.getNode(parentId)?.title
            val msg = if (folderTitle != null) "已加入「${folderTitle}」" else "已加入合集"
            _events.emit(HomeUiEvent.ShowMessage(msg))
        }
    }

    /** 先在收藏夹根目录建一个新文件夹，再把内容收进去（收藏目标弹层的「＋新建文件夹」）。 */
    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val folder = favoritesRepository.createFolder(null, folderName)
            favoritesRepository.addItem(parentId = folder.id, targetUri = uri, title = title)
            _events.emit(HomeUiEvent.ShowMessage("已加入「${folder.title}」"))
        }
    }

    /**
     * 统一网络直链与 M3U/M3U8 解析：
     * - 普通直链 / 单条 HLS (.m3u8) 直接起播；勾选「加入合集」则存为单条收藏。
     * - 多条目 M3U 频道列表直接生成播单起播第 1 项；勾选「加入合集」则批量导入目标合集。
     */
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
        val shouldProbePlaylist = StreamUrlParser.isLikelyPlaylistUrl(url)
        if (!shouldProbePlaylist) {
            saveFavoriteLink(url, StreamUrlParser.inferTitleFromUrl(url), favoriteFolderId, newFolderName)
            recordNetworkStream(targetUri, headers)
            onDone()
            onPlaySingle(targetUri, headers)
            return
        }
        if (_isResolvingStream.value) return
        viewModelScope.launch {
            _isResolvingStream.value = true
            try {
                val doc = runCatching {
                    m3uImportRepository.loadFromUrl(url, headers)
                }.getOrNull()
                val entries = doc?.parsed?.entries.orEmpty()
                if (entries.isNotEmpty() && !doc!!.parsed.isHlsMediaPlaylist) {
                    val playlist = entries.map { it.toPlaylistMediaItem() }
                    saveFavoritePlaylist(
                        entries = entries,
                        favoriteFolderId = favoriteFolderId,
                        newFolderName = newFolderName,
                    )
                    recordNetworkStream(targetUri, headers)
                    val firstHeaders = entries.first().httpHeaders.ifEmpty { headers }
                    onDone()
                    onPlayPlaylist(playlist.first(), playlist, firstHeaders)
                } else {
                    saveFavoriteLink(url, StreamUrlParser.inferTitleFromUrl(url), favoriteFolderId, newFolderName)
                    recordNetworkStream(targetUri, headers)
                    onDone()
                    onPlaySingle(targetUri, headers)
                }
            } finally {
                _isResolvingStream.value = false
            }
        }
    }

    /**
     * 打开本地文件选择器返回的 URI；若为本地 .m3u/.m3u8 列表则直接解析为播单起播，否则直接播单文件。
     */
    fun openLocalFileUri(
        uri: Uri,
        displayName: String? = null,
        onPlaySingle: (Uri) -> Unit,
        onPlayPlaylist: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
    ) {
        val fileName = (displayName ?: uri.lastPathSegment ?: uri.toString())
            .substringAfterLast('/')
            .lowercase()
        val isPlaylist = fileName.endsWith(".m3u") || fileName.endsWith(".m3u8")
        if (!isPlaylist) {
            onPlaySingle(uri)
            return
        }
        viewModelScope.launch {
            val doc = runCatching { m3uImportRepository.loadFromUri(uri) }.getOrNull()
            val entries = doc?.parsed?.entries.orEmpty()
            if (entries.isNotEmpty() && !doc!!.parsed.isHlsMediaPlaylist) {
                val playlist = entries.map { it.toPlaylistMediaItem() }
                onPlayPlaylist(playlist.first(), playlist, entries.first().httpHeaders)
            } else {
                onPlaySingle(uri)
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

    private fun M3uEntry.toPlaylistMediaItem(): VideoMediaItem = VideoMediaItem(
        id = url.hashCode().toLong(),
        uriString = url,
        displayName = title,
        durationMs = 0L,
        sizeBytes = 0L,
        width = 0,
        height = 0,
        dateModified = 0L,
        folderName = groupTitle.orEmpty(),
    )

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
