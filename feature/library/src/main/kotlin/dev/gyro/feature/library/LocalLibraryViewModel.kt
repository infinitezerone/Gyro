package dev.gyro.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.media.MediaFeedQueryState
import dev.gyro.core.domain.media.filterAccessibleHistory
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.toPlaylistMediaItem
import dev.gyro.core.ui.FolderViewMode
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 首页「本地」Tab 的 UI 状态。
 */
data class LocalLibraryUiState(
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
)

/**
 * 首页「本地」Tab 独立 ViewModel：管理媒体权限、本地目录扫描、排序/视图偏好与继续播放队列。
 */
@HiltViewModel
class LocalLibraryViewModel @Inject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val settingsRepository: SettingsRepository,
    playbackHistoryRepository: PlaybackHistoryRepository,
    private val m3uImportRepository: M3uImportRepository,
) : ViewModel() {

    private val queryState = MediaFeedQueryState(
        scope = viewModelScope,
        settingsRepository = settingsRepository,
        mediaPermission = mediaRepository.mediaPermission,
        started = SharingStarted.WhileSubscribed(5_000),
    )
    private val _isSearching = MutableStateFlow(false)

    private val localDisplayPrefs = settingsRepository.settings
        .map { it.toLocalDisplayPrefs() }
        .distinctUntilChanged()

    val uiState: StateFlow<LocalLibraryUiState> = combine(
        combine(
            observeMediaFeedUseCase(queryState.flow),
            queryState.flow,
            _isSearching,
            customFolderRepository.savedFolderUris.map { it.isNotEmpty() },
        ) { feed, query, isSearching, hasCustomFolders ->
            LocalLibraryUiState(
                mediaFeed = feed,
                hasCustomFolders = hasCustomFolders,
                searchQuery = query.searchQuery,
                isSearching = isSearching,
                sortOrder = query.sortOrder,
            )
        },
        mediaRepository.mediaPermission,
        mediaRepository.observeIsSyncing(),
        localDisplayPrefs,
    ) { state, permission, isSyncing, displayPrefs ->
        state.copy(
            hasPermission = permission.snapshot.granted,
            isPartialPermission = permission.snapshot.isPartial,
            isPermissionPermanentlyDenied = permission.isPermanentlyDenied,
            isLocalAccessResolved = true,
            isRefreshing = isSyncing,
            localFolderViewMode = displayPrefs.viewMode,
            localFolderSortOrder = displayPrefs.sortOrder,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = mediaRepository.mediaPermission.value.let { initialPermission ->
            val initialPrefs = settingsRepository.currentSettings.toLocalDisplayPrefs()
            LocalLibraryUiState(
                hasPermission = initialPermission.snapshot.granted,
                isPartialPermission = initialPermission.snapshot.isPartial,
                isPermissionPermanentlyDenied = initialPermission.isPermanentlyDenied,
                isLocalAccessResolved = false,
                localFolderViewMode = initialPrefs.viewMode,
                localFolderSortOrder = initialPrefs.sortOrder,
            )
        },
    )

    val resumeRecord: StateFlow<PlaybackProgress?> = combine(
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
        ).firstOrNull()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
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

    fun selectFolder(folder: FolderId?) {
        queryState.selectFolder(folder)
    }

    fun setSortOrder(order: VideoSortOrder) {
        queryState.setSortOrder(order)
    }

    fun setLocalFolderViewMode(mode: FolderViewMode) {
        viewModelScope.launch { settingsRepository.setLocalFolderViewMode(mode.toSettingsValue()) }
    }

    fun setLocalFolderSortOrder(order: FolderSortOrder) {
        viewModelScope.launch { settingsRepository.setLocalFolderSortOrder(order.toSettingsValue()) }
    }

    fun loadMore() {
        queryState.loadMore()
    }

    suspend fun playbackQueue(): List<VideoMediaItem> =
        playbackQueueFor(folderId = queryState.current.selectedFolder)

    suspend fun playbackQueueFor(folderId: FolderId?): List<VideoMediaItem> {
        val query = queryState.current
        return getPlaybackQueueUseCase(
            selectedFolder = folderId,
            searchQuery = query.searchQuery,
            sortOrder = query.sortOrder,
            readyFeed = uiState.value.mediaFeed as? MediaFeedState.Ready,
        )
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
        viewModelScope.launch { customFolderRepository.addFolder(treeUri) }
    }

    fun hideFolder(folderId: FolderId) {
        viewModelScope.launch { settingsRepository.hideFolder(folderId) }
    }

    fun openLocalFileUri(
        uri: Uri,
        displayName: String? = null,
        onPlaySingle: (Uri) -> Unit,
        onPlayPlaylist: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
    ) {
        if (!isPlaylistFile(uri, displayName)) {
            onPlaySingle(uri)
            return
        }
        viewModelScope.launch {
            val parsed = runCatching { m3uImportRepository.loadFromUri(uri) }.getOrNull()?.parsed
            val entries = parsed?.entries.orEmpty()
            if (entries.isNotEmpty() && parsed?.isHlsMediaPlaylist != true) {
                val items = entries.map { it.toPlaylistMediaItem() }
                onPlayPlaylist(items.first(), items, entries.first().httpHeaders)
            } else {
                onPlaySingle(uri)
            }
        }
    }
}

private data class LocalDisplayPrefs(
    val viewMode: FolderViewMode = FolderViewMode.GRID,
    val sortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
)

/**
 * 判断选中的文件是不是 M3U/M3U8 播放列表。
 *
 * 只按文件名后缀判断，不去读内容：非播放列表的大视频不应该为了判断类型白读整份文件。
 */
internal fun isPlaylistFile(uri: Uri, displayName: String? = null): Boolean {
    val fileName = (displayName ?: uri.lastPathSegment ?: uri.toString())
        .substringAfterLast('/')
        .lowercase()
    return fileName.endsWith(".m3u") || fileName.endsWith(".m3u8")
}

private fun UserSettings?.toLocalDisplayPrefs(): LocalDisplayPrefs = LocalDisplayPrefs(
    viewMode = FolderViewMode.fromSettingsValue(
        this?.localFolderViewMode.orEmpty(),
        FolderViewMode.GRID,
    ),
    sortOrder = FolderSortOrder.fromSettingsValue(this?.localFolderSortOrder.orEmpty()),
)
