package dev.gyro.feature.library

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.media.MediaFeedQueryState
import dev.gyro.core.domain.media.filterAccessibleHistory
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.isSupportedPlaylistFilename
import dev.gyro.core.model.toPlaylistMediaItem
import dev.gyro.core.ui.FolderViewMode
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OfflineDownloadsSummary(
    val completedCount: Int = 0,
    val activeCount: Int = 0,
    val totalBytes: Long = 0L,
    val previewLocalPath: String? = null,
) {
    val hasAny: Boolean get() = completedCount > 0 || activeCount > 0
}

/** UI state of the home 'Local' tab. */
data class LocalLibraryUiState(
    /** Starts as [MediaFeedState.Loading]: the library is unknown until the first snapshot. */
    val mediaFeed: MediaFeedState = MediaFeedState.Loading,
    val hasPermission: Boolean = false,
    val isPartialPermission: Boolean = false,
    val isPermissionPermanentlyDenied: Boolean = false,
    val hasCustomFolders: Boolean = false,
    val isLocalAccessResolved: Boolean = true,
    val isRefreshing: Boolean = false,
    val localFolderViewMode: FolderViewMode = FolderViewMode.GRID,
    val localFolderSortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
    val offlineDownloads: OfflineDownloadsSummary = OfflineDownloadsSummary(),
)

/** Standalone ViewModel for the home 'Local' tab: media permissions, local directory scanning, sort/view preferences and the continue-watching queue. */
@HiltViewModel
class LocalLibraryViewModel @Inject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val settingsRepository: SettingsRepository,
    playbackHistoryRepository: PlaybackHistoryRepository,
    private val m3uImportRepository: M3uImportRepository,
    downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository? = null,
) : ViewModel() {

    private val _localM3uFiles = MutableStateFlow<List<LocalM3uFile>>(emptyList())
    val localM3uFiles: StateFlow<List<LocalM3uFile>> = _localM3uFiles.asStateFlow()

    init {
        viewModelScope.launch {
            m3uImportRepository.observeLocalM3uFiles().collect { cached ->
                _localM3uFiles.value = cached
            }
        }
        refreshLocalM3uFiles()
    }

    private val queryState = MediaFeedQueryState(
        scope = viewModelScope,
        settingsRepository = settingsRepository,
        mediaPermission = mediaRepository.mediaPermission,
        started = SharingStarted.WhileSubscribed(5_000),
    )

    private val localDisplayPrefs = settingsRepository.settings
        .map { it.toLocalDisplayPrefs() }
        .onStart { emit(settingsRepository.currentSettings.toLocalDisplayPrefs()) }
        .distinctUntilChanged()

    private val offlineDownloadsSummary = downloadRepository.observeTasks()
        .onStart { emit(emptyList()) }
        .map { tasks ->
            val completed = tasks
                .filter { it.status == DownloadStatus.COMPLETED && !it.localPath.isNullOrBlank() }
                .sortedByDescending { it.completedAtMs ?: it.updatedAtMs }
            val activeCount = tasks.count {
                it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
            }
            OfflineDownloadsSummary(
                completedCount = completed.size,
                activeCount = activeCount,
                totalBytes = completed.sumOf { it.totalBytes.coerceAtLeast(0L) },
                previewLocalPath = completed.firstOrNull()?.localPath,
            )
        }
        .distinctUntilChanged()

    val uiState: StateFlow<LocalLibraryUiState> = combine(
        observeMediaFeedUseCase(queryState.flow),
        customFolderRepository.savedFolderUris.map { it.isNotEmpty() },
        mediaRepository.mediaPermission,
        mediaRepository.observeIsSyncing(),
        combine(localDisplayPrefs, offlineDownloadsSummary) { prefs, downloads -> prefs to downloads },
    ) { feed, hasCustomFolders, permission, isSyncing, (displayPrefs, downloads) ->
        LocalLibraryUiState(
            mediaFeed = feed,
            hasCustomFolders = hasCustomFolders,
            hasPermission = permission.snapshot.granted,
            isPartialPermission = permission.snapshot.isPartial,
            isPermissionPermanentlyDenied = permission.isPermanentlyDenied,
            isLocalAccessResolved = true,
            isRefreshing = isSyncing,
            localFolderViewMode = displayPrefs.viewMode,
            localFolderSortOrder = displayPrefs.sortOrder,
            offlineDownloads = downloads,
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
    ): PermissionRequestOutcome {
        val outcome = mediaRepository.resolveMediaPermissionRequest(attempt, rationaleAfter, nowElapsedMs)
        refreshLocalM3uFiles()
        return outcome
    }

    fun onReturnedFromMediaSettings() {
        mediaRepository.refreshMediaPermission(forceRescanIfGranted = true)
        refreshLocalM3uFiles()
    }

    fun refreshVideos() {
        queryState.refresh()
        refreshLocalM3uFiles()
    }

    fun refreshLocalM3uFiles() {
        viewModelScope.launch {
            _localM3uFiles.value = runCatching { m3uImportRepository.scanLocalM3uFiles() }.getOrDefault(emptyList())
        }
    }

    fun openLocalM3u(
        file: LocalM3uFile,
        onPlayPlaylist: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
        onPlaySingle: (Uri) -> Unit,
        onError: () -> Unit,
    ) {
        viewModelScope.launch {
            val doc = runCatching { m3uImportRepository.loadFromUri(file.uriString.toUri()) }.getOrNull()
            val parsed = doc?.parsed
            if (parsed == null) {
                onError()
                return@launch
            }
            if (parsed.isHlsMediaPlaylist) {
                onPlaySingle(file.uriString.toUri())
                return@launch
            }
            if (parsed.entries.isEmpty()) {
                onError()
                return@launch
            }
            val items = parsed.entries.map { it.toPlaylistMediaItem() }
            onPlayPlaylist(items.first(), items, parsed.entries.first().httpHeaders)
        }
    }

    fun importLocalM3uToCollection(
        file: LocalM3uFile,
        onResult: (title: String, count: Int) -> Unit,
        onError: () -> Unit,
    ) {
        val favRepo = favoritesRepository ?: return onError()
        viewModelScope.launch {
            val doc = runCatching { m3uImportRepository.loadFromUri(file.uriString.toUri()) }.getOrNull()
            val parsed = doc?.parsed
            if (parsed == null || parsed.isHlsMediaPlaylist || parsed.entries.isEmpty()) {
                onError()
                return@launch
            }
            val folder = favRepo.createFolder(null, doc.suggestedTitle)
            val added = favRepo.addItems(
                parentId = folder.id,
                items = parsed.entries.map { it.url to it.title },
            )
            onResult(folder.title, added)
        }
    }

    suspend fun deleteLocalM3uFile(file: LocalM3uFile): MediaDeleteResult {
        val result = m3uImportRepository.deleteLocalM3uFile(file.uriString.toUri())
        if (result is MediaDeleteResult.Deleted) {
            _localM3uFiles.update { list -> list.filterNot { it.uriString == file.uriString } }
            refreshLocalM3uFiles()
        }
        return result
    }

    fun setLocalFolderViewMode(mode: FolderViewMode) {
        viewModelScope.launch { settingsRepository.setLocalFolderViewMode(mode.toSettingsValue()) }
    }

    fun setLocalFolderSortOrder(order: FolderSortOrder) {
        viewModelScope.launch { settingsRepository.setLocalFolderSortOrder(order.toSettingsValue()) }
    }

    suspend fun playbackQueueFor(folderId: FolderId?): List<VideoMediaItem> {
        val query = queryState.current
        return getPlaybackQueueUseCase(
            selectedFolder = folderId,
            searchQuery = query.searchQuery,
            sortOrder = query.sortOrder,
            readyFeed = uiState.value.mediaFeed as? MediaFeedState.Ready,
        )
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
 * Whether the selected file is an M3U/M3U8 playlist.
 *
 * Checked by file extension only without reading the content: a large non-playlist video should not be read whole just to determine its type.
 */
internal fun isPlaylistFile(uri: Uri, displayName: String? = null): Boolean {
    val fileName = (displayName ?: uri.lastPathSegment ?: uri.toString())
        .substringAfterLast('/')
    return isSupportedPlaylistFilename(fileName)
}

private fun UserSettings?.toLocalDisplayPrefs(): LocalDisplayPrefs = LocalDisplayPrefs(
    viewMode = FolderViewMode.fromSettingsValue(
        this?.localFolderViewMode.orEmpty(),
        FolderViewMode.GRID,
    ),
    sortOrder = FolderSortOrder.fromSettingsValue(this?.localFolderSortOrder.orEmpty()),
)
