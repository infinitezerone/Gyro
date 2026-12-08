package dev.gyro.feature.home

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.M3uEntry
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject

sealed interface HomeUiEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : HomeUiEvent
    data class ShowMessage(val message: String) : HomeUiEvent
}

sealed interface ResolvedStreamMedia {
    data class Single(
        val uri: Uri,
        val headers: Map<String, String> = emptyMap(),
    ) : ResolvedStreamMedia

    data class Playlist(
        val entries: List<M3uEntry>,
        val items: List<VideoMediaItem>,
        val firstHeaders: Map<String, String>,
    ) : ResolvedStreamMedia
}

/**
 * 首页「网络」Tab 独立 ViewModel：管理远程服务器列表、连通性刷新、直链/M3U 解析与最近网络流。
 */
@HiltViewModel
class NetworkSourcesViewModel @Inject constructor(
    private val remoteSourceRepository: RemoteSourceRepository,
    private val deleteRemoteSourceUseCase: DeleteRemoteSourceUseCase,
    private val testRemoteSourceUseCase: TestRemoteSourceUseCase,
    private val m3uImportRepository: M3uImportRepository,
    private val settingsRepository: SettingsRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val favoritesRepository: FavoritesRepository,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
    remoteConnectionStatusStore: RemoteConnectionStatusStore,
) : ViewModel() {

    private val _events = MutableSharedFlow<HomeUiEvent>()
    val events: SharedFlow<HomeUiEvent> = _events.asSharedFlow()

    val remoteConnectionStatuses: StateFlow<Map<String, RemoteConnectionStatus>> =
        remoteConnectionStatusStore.statuses

    private val _isRefreshingRemoteSources = MutableStateFlow(false)
    val isRefreshingRemoteSources: StateFlow<Boolean> = _isRefreshingRemoteSources.asStateFlow()

    private val _isResolvingStream = MutableStateFlow(false)
    val isResolvingStream: StateFlow<Boolean> = _isResolvingStream.asStateFlow()

    val remoteSources: StateFlow<List<RemoteSource>> =
        remoteSourceRepository.observeSources()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val recentNetworkStreams: StateFlow<List<PlaybackProgress>> =
        playbackHistoryRepository.recentHistory
            .map { list -> list.filter { it.isNetworkStream } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val viewMode: StateFlow<NetworkSourceViewMode> = settingsRepository.settings
        .map { NetworkSourceViewMode.fromSettingsValue(it.networkSourceViewMode) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings
                ?.let { NetworkSourceViewMode.fromSettingsValue(it.networkSourceViewMode) }
                ?: NetworkSourceViewMode.GRID,
        )

    val sortOrder: StateFlow<NetworkSourceSortOrder> = settingsRepository.settings
        .map { NetworkSourceSortOrder.fromSettingsValue(it.networkSourceSortOrder) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings
                ?.let { NetworkSourceSortOrder.fromSettingsValue(it.networkSourceSortOrder) }
                ?: NetworkSourceSortOrder(),
        )

    fun setViewMode(mode: NetworkSourceViewMode) {
        viewModelScope.launch { settingsRepository.setNetworkSourceViewMode(mode.toSettingsValue()) }
    }

    fun setSortOrder(order: NetworkSourceSortOrder) {
        viewModelScope.launch { settingsRepository.setNetworkSourceSortOrder(order.toSettingsValue()) }
    }

    fun deleteRemoteSource(id: String) {
        viewModelScope.launch {
            deleteRemoteSourceUseCase(id)
            _events.emit(HomeUiEvent.ShowMessage("服务器已删除"))
        }
    }

    fun testRemoteSource(source: RemoteSource) {
        viewModelScope.launch { testRemoteSourceInternal(source) }
    }

    fun refreshRemoteSources(includeLocal: Boolean = true) {
        viewModelScope.launch {
            if (_isRefreshingRemoteSources.value) return@launch
            val targets = remoteSources.value.filter { includeLocal || !it.isLocalAddress }
            if (targets.isEmpty()) return@launch
            _isRefreshingRemoteSources.value = true
            try {
                supervisorScope {
                    targets.map { source ->
                        async { testRemoteSourceInternal(source) }
                    }.awaitAll()
                }
            } finally {
                _isRefreshingRemoteSources.value = false
            }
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
        viewModelScope.launch { playbackHistoryRepository.deleteProgress(uri) }
    }

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            val cachedFolders = favoritesRepository.observeAll().first().filter { it.isFolder }
            val outcome = mediaItemActions.addFavorite(
                uri = uri,
                title = title,
                parentId = parentId,
                cachedFolders = cachedFolders,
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
            recordNetworkStream(targetUri, headers)
            onDone()
            onPlaySingle(targetUri, headers)
            return
        }
        if (isResolvingStream.value) return
        viewModelScope.launch {
            when (val resolved = resolveNetworkLink(url, headers)) {
                null -> Unit
                is ResolvedStreamMedia.Playlist -> {
                    saveFavoritePlaylist(resolved.entries, favoriteFolderId, newFolderName)
                    recordNetworkStream(targetUri, headers)
                    onDone()
                    onPlayPlaylist(resolved.items.first(), resolved.items, resolved.firstHeaders)
                }
                is ResolvedStreamMedia.Single -> {
                    saveFavoriteLink(url, StreamUrlParser.inferTitleFromUrl(url), favoriteFolderId, newFolderName)
                    recordNetworkStream(resolved.uri, headers)
                    onDone()
                    onPlaySingle(resolved.uri, resolved.headers)
                }
            }
        }
    }

    /**
     * 解析用户输入的网络直链或 M3U/M3U8 地址。
     * 返回 `null` 表示当前已有解析任务在进行中，调用方应忽略重复提交。
     */
    suspend fun resolveNetworkLink(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): ResolvedStreamMedia? {
        val targetUri = url.toUri()
        if (!StreamUrlParser.isLikelyPlaylistUrl(url)) {
            return ResolvedStreamMedia.Single(uri = targetUri, headers = headers)
        }
        if (_isResolvingStream.value) return null
        _isResolvingStream.value = true
        return try {
            val parsed = runCatching { m3uImportRepository.loadFromUrl(url, headers) }.getOrNull()?.parsed
            val entries = parsed?.entries.orEmpty()
            if (entries.isNotEmpty() && parsed?.isHlsMediaPlaylist != true) {
                ResolvedStreamMedia.Playlist(
                    entries = entries,
                    items = entries.map { it.toPlaylistMediaItem() },
                    firstHeaders = entries.first().httpHeaders.ifEmpty { headers },
                )
            } else {
                ResolvedStreamMedia.Single(uri = targetUri, headers = headers)
            }
        } finally {
            _isResolvingStream.value = false
        }
    }

    private suspend fun testRemoteSourceInternal(source: RemoteSource) {
        try {
            testRemoteSourceUseCase(source, preserveExistingPassword = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 状态已由 TestRemoteSourceUseCase 写入 statusStore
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
            ?: favoritesRepository.getNode(targetFolderId)?.title
            ?: "合集"
        _events.emit(HomeUiEvent.ShowMessage("已加入「${folderTitle}」（${addedCount} 项）"))
    }
}

internal fun isPlaylistFile(uri: Uri, displayName: String? = null): Boolean {
    val fileName = (displayName ?: uri.lastPathSegment ?: uri.toString())
        .substringAfterLast('/')
        .lowercase()
    return fileName.endsWith(".m3u") || fileName.endsWith(".m3u8")
}

internal fun M3uEntry.toPlaylistMediaItem(): VideoMediaItem = VideoMediaItem(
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
