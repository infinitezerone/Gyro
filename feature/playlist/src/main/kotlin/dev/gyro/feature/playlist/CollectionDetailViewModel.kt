package dev.gyro.feature.playlist

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.VideoFileTypes
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Direct HTTP(S) files and playable remote-source files can be queued; local files cannot. */
internal fun FavoriteNode.isDownloadableCollectionItem(): Boolean {
    if (isFolder) return false
    val uri = targetUri
    if (StreamUrlParser.isDirectFileDownloadUrl(uri)) return true
    val remotePath = RemoteUri.path(uri) ?: return false
    return VideoFileTypes.isPlayableVideo(remotePath.substringAfterLast('/'))
}

sealed interface CollectionDetailEvent {
    data class ShowMessage(val message: String) : CollectionDetailEvent
    data class DownloadsQueued(val count: Int) : CollectionDetailEvent
}

data class CollectionDetailUiState(
    val title: String,
    val children: List<FavoriteNode> = emptyList(),
    val allFolders: List<FavoriteNode> = emptyList(),
    val childCounts: Map<String, Int> = emptyMap(),
    val downloadStatusByUri: Map<String, DownloadStatus> = emptyMap(),
    val completedLocalPathByUri: Map<String, String> = emptyMap(),
    val isLoading: Boolean = false,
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

    private val _events = Channel<CollectionDetailEvent>(Channel.BUFFERED)
    val events: Flow<CollectionDetailEvent> = _events.receiveAsFlow()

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
        favoritesRepository.observeChildren(folderId),
        favoritesRepository.observeAll(),
        downloadRepository.observeTasks().onStart { emit(emptyList()) },
    ) { children, all, tasks ->
        val currentTitle = all.firstOrNull { it.id == folderId }?.title ?: initialTitle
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
            children = children,
            allFolders = all.filter { it.isFolder },
            childCounts = all.mapNotNull { it.parentId }.groupingBy { it }.eachCount(),
            downloadStatusByUri = tasks.associate { it.remoteUri to it.status },
            completedLocalPathByUri = completedLocalPathMap,
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CollectionDetailUiState(title = initialTitle, isLoading = true),
    )

    /**
     * 把本地选中的文件加入当前合集。
     *
     * 扩展名为 m3u/m3u8 的文件按播放列表展开成多条，其余一律作为单条快捷方式；非播放列表文件
     * 不再交给 [M3uImportRepository] 去读，避免为一个大视频白读整份内容。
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

    /** 把网络地址加入当前合集；m3u/m3u8 链接按播放列表展开成多条。 */
    fun addLink(rawUrl: String) {
        val parsed = StreamUrlParser.parseSmartInput(rawUrl) ?: return
        viewModelScope.launch {
            val added = runCatching { importLink(parsed.url) }.getOrDefault(0)
            emitImportResult(added)
        }
    }

    /** Whether this collection shortcut points at a fetchable single video (not a folder/HLS). */
    fun canDownload(node: FavoriteNode): Boolean = node.isDownloadableCollectionItem()

    /** Queue the collection item as a download without changing the shortcut itself. */
    fun download(node: FavoriteNode) {
        if (!canDownload(node)) return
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

    /** Queue all downloadable collection items in one batch. */
    fun downloadAll(nodes: List<FavoriteNode>) {
        val targets = nodes.filter { canDownload(it) }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            var queued = 0
            for (node in targets) {
                if (runCatching { enqueueDownload(node) }.isSuccess) {
                    queued++
                }
            }
            if (queued > 0) {
                _events.send(CollectionDetailEvent.DownloadsQueued(queued))
            } else {
                val message = context.getString(dev.gyro.core.designsystem.R.string.download_enqueue_failed_message)
                _events.send(CollectionDetailEvent.ShowMessage(message))
            }
        }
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

    private fun looksLikePlaylist(displayName: String): Boolean {
        val lower = displayName.lowercase()
        return lower.endsWith(".m3u") || lower.endsWith(".m3u8")
    }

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
