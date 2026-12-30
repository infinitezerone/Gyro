package dev.gyro.feature.remote

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.remote.StreamProbeResult
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.util.NetworkMonitor
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.M3uEntry
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.toPlaylistMediaItem
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

sealed interface NetworkSourcesUiEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : NetworkSourcesUiEvent
    data object RemoteSourceDeleted : NetworkSourcesUiEvent
    data class PlaylistAddedToCollection(
        val folderTitle: String?,
        val addedCount: Int,
    ) : NetworkSourcesUiEvent
}

data class RemoteSourcesSnapshot(
    val items: List<RemoteSource> = emptyList(),
    val isLoaded: Boolean = false,
)

/** 首页「网络」Tab 三块主要数据的原子快照：首帧等三路查询齐备后一起切换，避免下方区块先后跳出。 */
data class NetworkHubSnapshot(
    val remoteSources: List<RemoteSource> = emptyList(),
    val recentNetworkStreams: List<PlaybackProgress> = emptyList(),
    val recentBrowserHistory: List<BrowserHistoryEntry> = emptyList(),
    val isLoaded: Boolean = false,
)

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
    private val browserHistoryRepository: BrowserHistoryRepository,
    private val favoritesRepository: FavoritesRepository,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
    private val streamUrlProber: StreamUrlProber,
    remoteConnectionStatusStore: RemoteConnectionStatusStore,
    networkMonitor: NetworkMonitor,
) : ViewModel() {

    val isLanAvailable: StateFlow<Boolean> = networkMonitor.isLanAvailable
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = networkMonitor.currentState().isLanAvailable,
        )

    private val _events = Channel<NetworkSourcesUiEvent>(Channel.BUFFERED)
    val events: Flow<NetworkSourcesUiEvent> = _events.receiveAsFlow()

    val remoteConnectionStatuses: StateFlow<Map<String, RemoteConnectionStatus>> =
        remoteConnectionStatusStore.statuses

    private val _isRefreshingRemoteSources = MutableStateFlow(false)
    val isRefreshingRemoteSources: StateFlow<Boolean> = _isRefreshingRemoteSources.asStateFlow()

    private val _isResolvingStream = MutableStateFlow(false)
    val isResolvingStream: StateFlow<Boolean> = _isResolvingStream.asStateFlow()

    val hubSnapshot: StateFlow<NetworkHubSnapshot> =
        combine(
            remoteSourceRepository.observeSources(),
            playbackHistoryRepository.observeRecentNetworkHistory(MAX_RECENT_HUB_ITEMS),
            browserHistoryRepository.observeRecent(MAX_RECENT_HUB_ITEMS),
        ) { sources, streams, visits ->
            NetworkHubSnapshot(
                remoteSources = sources,
                recentNetworkStreams = streams,
                recentBrowserHistory = visits,
                isLoaded = true,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = NetworkHubSnapshot(),
        )

    val remoteSourcesSnapshot: StateFlow<RemoteSourcesSnapshot> =
        hubSnapshot
            .map { RemoteSourcesSnapshot(items = it.remoteSources, isLoaded = it.isLoaded) }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = RemoteSourcesSnapshot(),
            )

    val remoteSources: StateFlow<List<RemoteSource>> =
        hubSnapshot
            .map { it.remoteSources }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeFolders()
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val recentNetworkStreams: StateFlow<List<PlaybackProgress>> =
        hubSnapshot
            .map { it.recentNetworkStreams }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val recentBrowserHistory: StateFlow<List<BrowserHistoryEntry>> =
        hubSnapshot
            .map { it.recentBrowserHistory }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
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

    fun setSortOrder(order: NetworkSourceSortOrder) {
        viewModelScope.launch { settingsRepository.setNetworkSourceSortOrder(order.toSettingsValue()) }
    }

    fun deleteRemoteSource(id: String) {
        viewModelScope.launch {
            deleteRemoteSourceUseCase(id)
            _events.send(NetworkSourcesUiEvent.RemoteSourceDeleted)
        }
    }

    fun testRemoteSource(source: RemoteSource) {
        viewModelScope.launch { testRemoteSourceInternal(source) }
    }

    fun refreshRemoteSources(includeLocal: Boolean = true) {
        viewModelScope.launch {
            if (_isRefreshingRemoteSources.value) return@launch
            val targets = hubSnapshot.value.remoteSources.filter { includeLocal || !it.isLocalAddress }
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

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            val cachedFolders = favoritesRepository.observeFolders().first()
            val outcome = mediaItemActions.addFavorite(
                uri = uri,
                title = title,
                parentId = parentId,
                cachedFolders = cachedFolders,
            )
            _events.send(NetworkSourcesUiEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.send(NetworkSourcesUiEvent.ActionFeedback(outcome))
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

    suspend fun probeStreamUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): StreamProbeResult = streamUrlProber.probe(url, headers)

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
        _events.send(
            NetworkSourcesUiEvent.PlaylistAddedToCollection(
                folderTitle = folderTitle,
                addedCount = addedCount,
            ),
        )
    }

    private companion object {
        const val MAX_RECENT_HUB_ITEMS = 4
    }
}
