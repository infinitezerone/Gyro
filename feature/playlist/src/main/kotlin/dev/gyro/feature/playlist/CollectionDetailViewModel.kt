package dev.gyro.feature.playlist

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.extractLocalM3uUri
import dev.gyro.core.model.isSupportedPlaylistFilename
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Direct HTTP(S) files, HLS `.m3u8` VOD streams, and playable remote-source files can be queued. */
internal fun FavoriteNode.isDownloadableCollectionItem(): Boolean {
    if (isFolder) return false
    val uri = targetUri
    if (StreamUrlParser.isDownloadableHttpUrl(uri)) return true
    val remotePath = RemoteUri.path(uri) ?: return false
    return VideoFileTypes.isPlayableVideo(remotePath.substringAfterLast('/'))
}

sealed interface HlsQualityPickerState {
    val node: FavoriteNode
    val replaceExisting: Boolean

    data class Probing(
        override val node: FavoriteNode,
        override val replaceExisting: Boolean = false,
    ) : HlsQualityPickerState

    data class Ready(
        override val node: FavoriteNode,
        val variants: List<HlsResolvedVariant>,
        override val replaceExisting: Boolean = false,
    ) : HlsQualityPickerState
}

sealed interface CollectionDetailEvent {
    data class ShowMessage(val message: String) : CollectionDetailEvent
    data class DownloadsQueued(
        val count: Int,
        val skippedUnsupported: Int = 0,
    ) : CollectionDetailEvent
}

data class CollectionDetailUiState(
    val title: String,
    val children: List<FavoriteNode> = emptyList(),
    val allFolders: List<FavoriteNode> = emptyList(),
    val childCounts: Map<String, Int> = emptyMap(),
    val downloadStatusByUri: Map<String, DownloadStatus> = emptyMap(),
    val completedLocalPathByUri: Map<String, String> = emptyMap(),
    val hlsPicker: HlsQualityPickerState? = null,
    val isLoading: Boolean = false,
    val isLocalM3u: Boolean = false,
    val entryHeadersByUri: Map<String, Map<String, String>> = emptyMap(),
)

private data class LocalM3uDetailState(
    val isLoading: Boolean = true,
    val title: String? = null,
    val entries: List<FavoriteNode> = emptyList(),
    val entryHeadersByUri: Map<String, Map<String, String>> = emptyMap(),
)

@HiltViewModel(assistedFactory = CollectionDetailViewModel.Factory::class)
class CollectionDetailViewModel @AssistedInject constructor(
    @Assisted("folderId") private val folderId: String,
    @Assisted("initialTitle") private val initialTitle: String,
    private val favoritesRepository: FavoritesRepository,
    private val m3uImportRepository: M3uImportRepository,
    private val settingsRepository: SettingsRepository,
    private val downloadRepository: DownloadRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val localM3uUriString: String? = extractLocalM3uUri(folderId)
    private val isLocalM3u: Boolean = localM3uUriString != null
    private val localM3uState = MutableStateFlow(LocalM3uDetailState(isLoading = isLocalM3u))

    private val _events = Channel<CollectionDetailEvent>(Channel.BUFFERED)
    val events: Flow<CollectionDetailEvent> = _events.receiveAsFlow()

    private val hlsPickerState = MutableStateFlow<HlsQualityPickerState?>(null)
    private var hlsProbeJob: Job? = null

    init {
        if (localM3uUriString != null) {
            viewModelScope.launch {
                val doc = runCatching { m3uImportRepository.loadFromUri(localM3uUriString.toUri()) }.getOrNull()
                val parsed = doc?.parsed
                val nodes = when {
                    parsed == null -> emptyList()
                    parsed.isHlsMediaPlaylist -> listOf(
                        FavoriteNode(
                            id = "m3u:0:$localM3uUriString",
                            parentId = folderId,
                            isFolder = false,
                            title = doc.suggestedTitle,
                            targetUri = localM3uUriString,
                            createdAtEpochMs = 0L,
                        )
                    )
                    else -> parsed.entries.mapIndexed { index, entry ->
                        FavoriteNode(
                            id = "m3u:$index:${entry.url}",
                            parentId = folderId,
                            isFolder = false,
                            title = entry.title,
                            targetUri = entry.url,
                            createdAtEpochMs = index.toLong(),
                        )
                    }
                }
                val headersByUri = if (parsed != null && !parsed.isHlsMediaPlaylist) {
                    parsed.entries
                        .filter { it.httpHeaders.isNotEmpty() }
                        .associate { it.url to it.httpHeaders }
                } else {
                    emptyMap()
                }
                localM3uState.value = LocalM3uDetailState(
                    isLoading = false,
                    title = doc?.suggestedTitle,
                    entries = nodes,
                    entryHeadersByUri = headersByUri,
                )
            }
        }
    }

    val viewMode: StateFlow<PlaylistViewMode> = settingsRepository.settings
        .map { PlaylistViewMode.fromSettingsValue(it.collectionDetailViewMode) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings
                ?.let { PlaylistViewMode.fromSettingsValue(it.collectionDetailViewMode) }
                ?: PlaylistViewMode.LIST,
        )

    val sortOrder: StateFlow<PlaylistSortOrder> = settingsRepository.settings
        .map { PlaylistSortOrder.fromSettingsValue(it.collectionDetailSortOrder) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings
                ?.let { PlaylistSortOrder.fromSettingsValue(it.collectionDetailSortOrder) }
                ?: PlaylistSortOrder(),
        )

    fun setViewMode(mode: PlaylistViewMode) {
        viewModelScope.launch {
            settingsRepository.setCollectionDetailViewMode(mode.toSettingsValue())
        }
    }

    fun setSortOrder(order: PlaylistSortOrder) {
        viewModelScope.launch {
            settingsRepository.setCollectionDetailSortOrder(order.toSettingsValue())
        }
    }

    val state: StateFlow<CollectionDetailUiState> = combine(
        if (isLocalM3u) flowOf(emptyList()) else favoritesRepository.observeChildren(folderId),
        if (isLocalM3u) flowOf(emptyList()) else favoritesRepository.observeAll(),
        downloadRepository.observeTasks().onStart { emit(emptyList()) },
        hlsPickerState,
        localM3uState,
    ) { children, all, tasks, hlsPicker, localM3u ->
        val currentTitle = if (isLocalM3u) {
            localM3u.title?.takeIf { it.isNotBlank() } ?: initialTitle
        } else {
            all.firstOrNull { it.id == folderId }?.title ?: initialTitle
        }
        val completedLocalPathMap = tasks
            .mapNotNull { task ->
                val localPath = task.localPath?.takeIf {
                    task.status == DownloadStatus.COMPLETED && it.isNotBlank()
                } ?: return@mapNotNull null
                task.remoteUri to localPath
            }
            .toMap()
        CollectionDetailUiState(
            title = currentTitle,
            children = if (isLocalM3u) localM3u.entries else children,
            allFolders = if (isLocalM3u) emptyList() else all.filter { it.isFolder },
            childCounts = if (isLocalM3u) emptyMap() else all.mapNotNull { it.parentId }.groupingBy { it }.eachCount(),
            downloadStatusByUri = tasks.associate { it.remoteUri to it.status },
            completedLocalPathByUri = completedLocalPathMap,
            hlsPicker = hlsPicker,
            isLoading = isLocalM3u && localM3u.isLoading,
            isLocalM3u = isLocalM3u,
            entryHeadersByUri = if (isLocalM3u) localM3u.entryHeadersByUri else emptyMap(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CollectionDetailUiState(
            title = initialTitle,
            isLoading = true,
            isLocalM3u = isLocalM3u,
        ),
    )

        /**
     * Adds locally selected files to the current collection.
     *
     * Files with m3u/m3u8 extension expand into multiple entries as playlists; everything else becomes a single shortcut; non-playlist files
     * are no longer handed to [M3uImportRepository] to read, avoiding reading a whole large video for nothing.
     */
    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var added = 0
            for (uri in uris) {
                added += runCatching { importFile(uri) }.getOrDefault(0)
            }
            emitImportResult(added)
        }
    }

    /** Adds a network address to the current collection; m3u/m3u8 links expand into multiple entries as playlists. */
    fun addLink(rawUrl: String) {
        val parsed = StreamUrlParser.parseSmartInput(rawUrl) ?: return
        viewModelScope.launch {
            val added = runCatching { importLink(parsed.url) }.getOrDefault(0)
            emitImportResult(added)
        }
    }

    /** Whether this collection shortcut points at a fetchable single video or HLS VOD stream. */
    fun canDownload(node: FavoriteNode): Boolean = node.isDownloadableCollectionItem()

    /** Queue the collection item as a download without changing the shortcut itself. */
    fun download(node: FavoriteNode) {
        if (!canDownload(node)) return
        if (StreamUrlParser.isHlsPlaylistUrl(node.targetUri)) {
            startHlsProbe(node, replaceExisting = false)
            return
        }
        viewModelScope.launch {
            val result = runCatching { enqueueDownload(node) }
            if (result.isSuccess) {
                _events.send(CollectionDetailEvent.DownloadsQueued(1))
            } else {
                val message = context.getString(dev.gyro.core.designsystem.R.string.download_enqueue_failed_message)
                _events.send(CollectionDetailEvent.ShowMessage(message))
            }
        }
    }

    /** Re-probe an already downloaded HLS item so the user can replace it with another quality. */
    fun redownloadHls(node: FavoriteNode) {
        if (!StreamUrlParser.isHlsPlaylistUrl(node.targetUri)) return
        startHlsProbe(node, replaceExisting = true)
    }

    fun dismissHlsPicker() {
        hlsProbeJob?.cancel()
        hlsProbeJob = null
        hlsPickerState.value = null
    }

    fun selectHlsVariant(variant: HlsResolvedVariant) {
        val currentPicker = hlsPickerState.value ?: return
        val node = currentPicker.node
        val replaceExisting = currentPicker.replaceExisting
        hlsPickerState.value = null
        viewModelScope.launch {
            try {
                downloadRepository.enqueueHlsUrl(
                    url = node.targetUri,
                    variantUrl = variant.variant.url,
                    displayName = node.title,
                    estimatedBytes = variant.estimatedBytes ?: -1L,
                    replaceExisting = replaceExisting,
                )
                _events.send(CollectionDetailEvent.DownloadsQueued(1))
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                val message = context.getString(dev.gyro.core.designsystem.R.string.download_enqueue_failed_message)
                _events.send(CollectionDetailEvent.ShowMessage(message))
            }
        }
    }

    private fun startHlsProbe(node: FavoriteNode, replaceExisting: Boolean) {
        hlsProbeJob?.cancel()
        hlsPickerState.value = HlsQualityPickerState.Probing(node, replaceExisting)
        hlsProbeJob = viewModelScope.launch {
            try {
                when (val probe = downloadRepository.probeHlsUrl(node.targetUri)) {
                    is HlsProbeResult.ReadySingle -> {
                        hlsPickerState.value = null
                        downloadRepository.enqueueHlsUrl(
                            url = node.targetUri,
                            variantUrl = probe.targetUrl,
                            displayName = node.title,
                            estimatedBytes = probe.estimatedBytes ?: -1L,
                            replaceExisting = replaceExisting,
                        )
                        _events.send(CollectionDetailEvent.DownloadsQueued(1))
                    }
                    is HlsProbeResult.ReadyMaster -> {
                        hlsPickerState.value = HlsQualityPickerState.Ready(
                            node = node,
                            variants = probe.variants,
                            replaceExisting = replaceExisting,
                        )
                    }
                    HlsProbeResult.LiveNotSupported -> {
                        hlsPickerState.value = null
                        val message = context.getString(
                            dev.gyro.core.designsystem.R.string.download_hls_live_unsupported,
                        )
                        _events.send(CollectionDetailEvent.ShowMessage(message))
                    }
                    is HlsProbeResult.UnsupportedEncryption -> {
                        hlsPickerState.value = null
                        val message = context.getString(
                            dev.gyro.core.designsystem.R.string.download_hls_drm_unsupported_fmt,
                            probe.method,
                        )
                        _events.send(CollectionDetailEvent.ShowMessage(message))
                    }
                    is HlsProbeResult.Failed -> {
                        hlsPickerState.value = null
                        val message = context.getString(
                            dev.gyro.core.designsystem.R.string.download_hls_probe_failed,
                        )
                        _events.send(CollectionDetailEvent.ShowMessage(message))
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                hlsPickerState.value = null
                val message = context.getString(dev.gyro.core.designsystem.R.string.download_enqueue_failed_message)
                _events.send(CollectionDetailEvent.ShowMessage(message))
            }
        }
    }

    /** Queue all downloadable collection items in one batch (auto-picks highest HLS variant). */
    fun downloadAll(nodes: List<FavoriteNode>) {
        val targets = nodes.filter { canDownload(it) }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            var queued = 0
            var skippedUnsupported = 0
            for (node in targets) {
                if (StreamUrlParser.isHlsPlaylistUrl(node.targetUri)) {
                    if (enqueueBestHlsVariant(node)) {
                        queued++
                    } else {
                        skippedUnsupported++
                    }
                } else {
                    if (runCatching { enqueueDownload(node) }.isSuccess) {
                        queued++
                    } else {
                        skippedUnsupported++
                    }
                }
            }
            when {
                queued > 0 -> _events.send(CollectionDetailEvent.DownloadsQueued(queued, skippedUnsupported))
                skippedUnsupported > 0 -> _events.send(
                    CollectionDetailEvent.ShowMessage(
                        context.getString(dev.gyro.core.designsystem.R.string.download_hls_batch_all_unsupported),
                    ),
                )
                else -> _events.send(
                    CollectionDetailEvent.ShowMessage(
                        context.getString(dev.gyro.core.designsystem.R.string.download_enqueue_failed_message),
                    ),
                )
            }
        }
    }

    private suspend fun enqueueBestHlsVariant(node: FavoriteNode): Boolean = try {
        when (val probe = downloadRepository.probeHlsUrl(node.targetUri)) {
            is HlsProbeResult.ReadySingle -> {
                downloadRepository.enqueueHlsUrl(
                    url = node.targetUri,
                    variantUrl = probe.targetUrl,
                    displayName = node.title,
                    estimatedBytes = probe.estimatedBytes ?: -1L,
                )
                true
            }
            is HlsProbeResult.ReadyMaster -> {
                val best = probe.variants.firstOrNull() ?: return false
                downloadRepository.enqueueHlsUrl(
                    url = node.targetUri,
                    variantUrl = best.variant.url,
                    displayName = node.title,
                    estimatedBytes = best.estimatedBytes ?: -1L,
                )
                true
            }
            HlsProbeResult.LiveNotSupported,
            is HlsProbeResult.UnsupportedEncryption,
            is HlsProbeResult.Failed,
            -> false
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        false
    }

    private suspend fun enqueueDownload(node: FavoriteNode) {
        val uri = node.targetUri
        if (StreamUrlParser.isDirectFileDownloadUrl(uri)) {
            downloadRepository.enqueueUrl(
                url = uri,
                displayName = node.title,
                totalBytes = -1L,
            )
            return
        }
        val type = RemoteUri.type(uri) ?: error("Unsupported collection download URI")
        val sourceId = RemoteUri.sourceId(uri) ?: error("Missing remote source id")
        val path = RemoteUri.path(uri) ?: error("Missing remote path")
        require(VideoFileTypes.isPlayableVideo(path.substringAfterLast('/'))) {
            "Not a playable remote video"
        }
        downloadRepository.enqueue(
            sourceId = sourceId,
            sourceType = type,
            path = path,
            totalBytes = -1L,
        )
    }

    private suspend fun importFile(uri: Uri): Int {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val displayName = resolveDisplayName(uri)
        if (!looksLikePlaylist(displayName)) {
            favoritesRepository.addItem(folderId, uri.toString(), displayName)
            return 1
        }
        val entries = m3uImportRepository.loadFromUri(uri).parsed.entries
        if (entries.isEmpty()) {
            favoritesRepository.addItem(folderId, uri.toString(), displayName)
            return 1
        }
        return favoritesRepository.addItems(folderId, entries.map { it.url to it.title })
    }

    private suspend fun importLink(url: String): Int {
        if (!StreamUrlParser.isLikelyPlaylistUrl(url)) {
            favoritesRepository.addItem(folderId, url, StreamUrlParser.inferTitleFromUrl(url))
            return 1
        }
        val document = m3uImportRepository.loadFromUrl(url)
        val entries = document.parsed.entries
        if (entries.isEmpty() || document.parsed.isHlsMediaPlaylist) {
            favoritesRepository.addItem(folderId, url, StreamUrlParser.inferTitleFromUrl(url))
            return 1
        }
        return favoritesRepository.addItems(folderId, entries.map { it.url to it.title })
    }

    private fun looksLikePlaylist(displayName: String): Boolean =
        isSupportedPlaylistFilename(displayName)

    private fun resolveDisplayName(uri: Uri): String {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching {
                context.contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (index >= 0) {
                                cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { return it }
                            }
                        }
                    }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: uri.toString()
    }

    private fun emitImportResult(added: Int) {
        val message = if (added > 0) {
            context.getString(dev.gyro.core.designsystem.R.string.collection_import_result_fmt, added)
        } else {
            context.getString(dev.gyro.core.designsystem.R.string.collection_import_none)
        }
        viewModelScope.launch { _events.send(CollectionDetailEvent.ShowMessage(message)) }
    }

    fun createFolder(title: String, onCreated: (FavoriteNode) -> Unit = {}) {
        viewModelScope.launch {
            onCreated(favoritesRepository.createFolder(folderId, title))
        }
    }

    fun rename(id: String, title: String) {
        viewModelScope.launch { favoritesRepository.rename(id, title) }
    }

    fun saveLocalM3uToCollection() {
        val uriStr = localM3uUriString ?: return
        viewModelScope.launch {
            val doc = runCatching { m3uImportRepository.loadFromUri(uriStr.toUri()) }.getOrNull()
            val parsed = doc?.parsed
            if (parsed == null || parsed.isHlsMediaPlaylist || parsed.entries.isEmpty()) {
                _events.send(
                    CollectionDetailEvent.ShowMessage(
                        context.getString(R.string.playlist_local_m3u_open_failed)
                    )
                )
                return@launch
            }
            val folder = favoritesRepository.createFolder(null, doc.suggestedTitle)
            val added = favoritesRepository.addItems(
                parentId = folder.id,
                items = parsed.entries.map { it.url to it.title },
            )
            _events.send(
                CollectionDetailEvent.ShowMessage(
                    context.getString(R.string.playlist_local_m3u_saved_fmt, folder.title, added)
                )
            )
        }
    }

    fun move(id: String, newParentId: String?) {
        viewModelScope.launch { favoritesRepository.move(id, newParentId) }
    }

    fun moveNodes(ids: Collection<String>, newParentId: String?) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            for (id in ids) {
                favoritesRepository.move(id, newParentId)
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch { favoritesRepository.delete(id) }
    }

    fun deleteNodes(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            for (id in ids) {
                favoritesRepository.delete(id)
            }
        }
    }

    fun movableFoldersFor(nodeId: String, allFolders: List<FavoriteNode>): List<FavoriteNode> =
        movableFoldersFor(listOf(nodeId), allFolders)

    fun movableFoldersFor(nodeIds: Collection<String>, allFolders: List<FavoriteNode>): List<FavoriteNode> {
        val childrenMap = allFolders.groupBy { it.parentId }
        val excluded = nodeIds.toMutableSet()
        val queue = ArrayDeque(nodeIds)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            childrenMap[current].orEmpty().forEach { child ->
                if (excluded.add(child.id)) queue += child.id
            }
        }
        return allFolders.filter { it.id !in excluded }
    }

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("folderId") folderId: String,
            @Assisted("initialTitle") initialTitle: String,
        ): CollectionDetailViewModel
    }
}
