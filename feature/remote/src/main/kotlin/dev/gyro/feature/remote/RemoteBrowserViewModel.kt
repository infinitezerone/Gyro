package dev.gyro.feature.remote

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.UserSettings
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RemoteViewMode {
    LIST,
    GRID,
}

enum class RemoteSortField {
    NAME,
    LATEST,
    SIZE;

    fun defaultOrder(): RemoteSortOrder = when (this) {
        NAME -> RemoteSortOrder.NAME_ASC
        LATEST -> RemoteSortOrder.LATEST_DESC
        SIZE -> RemoteSortOrder.SIZE_DESC
    }
}

/** Remote directory listing sort; folders always precede files, and entries inside are ordered by the chosen sort. */
enum class RemoteSortOrder {
    NAME_ASC,
    NAME_DESC,
    LATEST_DESC,
    LATEST_ASC,
    SIZE_DESC,
    SIZE_ASC;

    val field: RemoteSortField
        get() = when (this) {
            NAME_ASC, NAME_DESC -> RemoteSortField.NAME
            LATEST_DESC, LATEST_ASC -> RemoteSortField.LATEST
            SIZE_DESC, SIZE_ASC -> RemoteSortField.SIZE
        }

    val isAscending: Boolean
        get() = when (this) {
            NAME_ASC, LATEST_ASC, SIZE_ASC -> true
            NAME_DESC, LATEST_DESC, SIZE_DESC -> false
        }

    fun toggleDirection(): RemoteSortOrder = when (this) {
        NAME_ASC -> NAME_DESC
        NAME_DESC -> NAME_ASC
        LATEST_DESC -> LATEST_ASC
        LATEST_ASC -> LATEST_DESC
        SIZE_DESC -> SIZE_ASC
        SIZE_ASC -> SIZE_DESC
    }

    fun toSettingsValue(): String = name

    companion object {
        fun fromSettingsValue(raw: String): RemoteSortOrder =
            entries.firstOrNull { it.name == raw } ?: NAME_ASC
    }
}

sealed interface RemoteBrowserEvent {
    data object SourceDeleted : RemoteBrowserEvent
    data object DownloadQueued : RemoteBrowserEvent
    data class BatchDownloadQueued(val count: Int) : RemoteBrowserEvent
    data class ShowMessage(val message: String) : RemoteBrowserEvent
}

data class RemoteBrowserUiState(
    val source: RemoteSource? = null,
    /** Directory stack: the top is the current directory; the root is an empty stack. */
    val pathStack: List<String> = emptyList(),
    val entries: List<RemoteFileEntry> = emptyList(),
    val isLoading: Boolean = false,
    /** Pull-to-refresh in progress: the list stays visible and the refresh is expressed by the pull indicator. */
    val isRefreshing: Boolean = false,
    val error: RemoteError? = null,
    val sortOrder: RemoteSortOrder = RemoteSortOrder.NAME_ASC,
    val videoOnly: Boolean = false,
    /** Committed search query; [filteredEntries] honors only this. */
    val committedSearchQuery: String = "",
    val isSearching: Boolean = false,
    /** Server-side paging: start offset of the next page; null means no more. */
    val nextOffset: Int? = null,
    val isLoadingMore: Boolean = false,
    val totalCount: Int? = null,
    val downloadStatusByPath: Map<String, DownloadStatus> = emptyMap(),
    val completedLocalPathByPath: Map<String, String> = emptyMap(),
) {
    val filteredEntries: List<RemoteFileEntry>
        get() {
            val base = if (videoOnly) {
                entries.filter { it.isDirectory || it.isPlayableVideo }
            } else {
                entries
            }
            val q = committedSearchQuery.trim()
            if (q.isEmpty()) return base
            return base.filter { entry ->
                entry.name.contains(q, ignoreCase = true) ||
                    entry.displayTitle.contains(q, ignoreCase = true)
            }
        }

    val currentPath: String get() = pathStack.lastOrNull().orEmpty()

    /** Path label shown in the breadcrumbs. */
    val pathLabel: String
        get() = if (pathStack.isEmpty()) "/" else "/" + pathStack.joinToString("/") { it.trim('/') }

    /** Per-level directory name list shown in the breadcrumbs. */
    val breadcrumbSegments: List<String>
        get() = pathStack.map { it.trim('/').substringAfterLast('/') }

    /** Current directory name (top bar title; falls back to the source name at the root). */
    val currentFolderName: String
        get() = currentPath.trim('/').substringAfterLast('/')
}

@HiltViewModel(assistedFactory = RemoteBrowserViewModel.Factory::class)
class RemoteBrowserViewModel @AssistedInject constructor(
    private val browseDirectory: BrowseRemoteDirectoryUseCase,
    private val remoteSourceRepository: RemoteSourceRepository,
    private val downloadRepository: DownloadRepository,
    private val favoritesRepository: FavoritesRepository,
    private val settingsRepository: SettingsRepository,
    @Assisted("sourceId") val sourceId: String,
    @Assisted("initialPath") initialPath: String?,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("sourceId") sourceId: String,
            @Assisted("initialPath") initialPath: String?,
        ): RemoteBrowserViewModel
    }

    val searchQueryState: TextFieldState = TextFieldState()

    private val _state = MutableStateFlow(
        RemoteBrowserUiState(pathStack = initialPath.toPathStack())
    )
    private val persistedSortOrder = settingsRepository.settings
        .map { RemoteSortOrder.fromSettingsValue(it.remoteBrowserSortOrder) }
        .distinctUntilChanged()

    val state: StateFlow<RemoteBrowserUiState> = combine(
        _state,
        persistedSortOrder,
        downloadRepository.observeTasks().onStart { emit(emptyList()) },
    ) { ui, sortOrder, tasks ->
        val sourceTasks = tasks.filter { it.sourceId == sourceId }
        val statusMap = sourceTasks.associate { it.path to it.status }
        val localPathMap = sourceTasks
            .mapNotNull { task ->
                val localPath = task.localPath?.takeIf {
                    task.status == DownloadStatus.COMPLETED && it.isNotBlank()
                } ?: return@mapNotNull null
                task.path to localPath
            }
            .toMap()
        ui.copy(
            sortOrder = sortOrder,
            entries = sortEntries(ui.entries, sortOrder),
            downloadStatusByPath = statusMap,
            completedLocalPathByPath = localPathMap,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = RemoteBrowserUiState(
            pathStack = initialPath.toPathStack(),
            sortOrder = settingsRepository.currentSettings
                ?.let { RemoteSortOrder.fromSettingsValue(it.remoteBrowserSortOrder) }
                ?: RemoteSortOrder.NAME_ASC,
        ),
    )

    private val _events = Channel<RemoteBrowserEvent>(Channel.BUFFERED)
    val events: Flow<RemoteBrowserEvent> = _events.receiveAsFlow()

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val viewMode: StateFlow<RemoteViewMode> = settingsRepository.settings
        .map {
            if (it.remoteBrowserViewMode == UserSettings.VIEW_MODE_GRID) {
                RemoteViewMode.GRID
            } else {
                RemoteViewMode.LIST
            }
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = if (settingsRepository.currentSettings?.remoteBrowserViewMode == UserSettings.VIEW_MODE_GRID) {
                RemoteViewMode.GRID
            } else {
                RemoteViewMode.LIST
            },
        )

    fun setViewMode(mode: RemoteViewMode) {
        viewModelScope.launch {
            settingsRepository.setRemoteBrowserViewMode(
                if (mode == RemoteViewMode.GRID) UserSettings.VIEW_MODE_GRID else UserSettings.VIEW_MODE_LIST,
            )
        }
    }

    private var browseJob: Job? = null

    /** Separate from [browseJob]: paging must not cancel an ongoing directory refresh, or vice versa. */
    private var loadMoreJob: Job? = null

    init {
        viewModelScope.launch {
            snapshotFlow { searchQueryState.text.isBlank() }
                .distinctUntilChanged()
                .collect { blank ->
                    if (blank) {
                        _state.update { it.copy(committedSearchQuery = "") }
                    }
                }
        }
        viewModelScope.launch {
            var initialized = false
            // Continuously observe server config changes: returning from edit re-fetches; if the source was deleted, exit the browser automatically.
            remoteSourceRepository.observeSources()
                .map { list -> list.firstOrNull { it.id == sourceId } }
                .distinctUntilChanged()
                .collect { observed ->
                    val source = observed ?: remoteSourceRepository.getSource(sourceId)
                    if (source == null) {
                        _events.send(RemoteBrowserEvent.SourceDeleted)
                        return@collect
                    }
                    val previous = _state.value.source
                    _state.update { it.copy(source = source) }
                    if (!initialized) {
                        initialized = true
                        showCachedThenRefresh()
                    } else if (source != previous) {
                        refresh()
                    }
                }
        }
    }

    /** Favorites folder shortcut jump: expands the initial path into the full directory stack. */
    private fun String?.toPathStack(): List<String> {
        val segments = orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return emptyList()
        return segments.indices.map { i -> "/" + segments.take(i + 1).joinToString("/") }
    }

    fun navigateTo(path: String) {
        searchQueryState.clearText()
        _state.update {
            it.copy(
                pathStack = it.pathStack + path,
                isSearching = false,
                committedSearchQuery = "",
            )
        }
        showCachedThenRefresh()
    }

    fun goUp() {
        searchQueryState.clearText()
        _state.update {
            it.copy(
                pathStack = it.pathStack.dropLast(1),
                isSearching = false,
                committedSearchQuery = "",
            )
        }
        showCachedThenRefresh()
    }

    /** Breadcrumb jump: [depth] 0 means the root; a positive value keeps the first [depth] levels from the stack bottom. */
    fun navigateToBreadcrumb(depth: Int) {
        val targetDepth = depth.coerceIn(0, _state.value.pathStack.size)
        if (targetDepth == _state.value.pathStack.size) return
        searchQueryState.clearText()
        _state.update {
            it.copy(
                pathStack = it.pathStack.take(targetDepth),
                isSearching = false,
                committedSearchQuery = "",
            )
        }
        showCachedThenRefresh()
    }

    fun toggleSearch(active: Boolean) {
        if (!active) {
            searchQueryState.clearText()
        }
        _state.update {
            it.copy(
                isSearching = active,
                committedSearchQuery = if (active) it.committedSearchQuery else "",
            )
        }
    }

        /**
     * Only updates the input draft; filtering happens in [submitSearch].
     * Clearing the input is the exception: clearing equals undoing the search, so the list must immediately return to the full current directory.
     */
    fun onSearchQueryChange(query: String) {
        if (searchQueryState.text.toString() != query) {
            searchQueryState.setTextAndPlaceCursorAtEnd(query)
        }
        if (query.isBlank()) {
            _state.update { it.copy(committedSearchQuery = "") }
        }
    }

    /** Submits the current draft; an empty draft leaves the committed results unchanged. */
    fun submitSearch() {
        val trimmed = searchQueryState.text.toString().trim()
        if (trimmed.isNotEmpty()) {
            _state.update { it.copy(committedSearchQuery = trimmed) }
        }
    }

    /** Switches sorting: writes settings and reorders immediately via the state flow (no remote re-fetch needed). */
    fun setSortOrder(order: RemoteSortOrder) {
        viewModelScope.launch {
            settingsRepository.setRemoteBrowserSortOrder(order.toSettingsValue())
        }
    }

    fun toggleVideoOnly() {
        _state.update { it.copy(videoOnly = !it.videoOnly) }
    }

    /** Favorites a remote video or directory shortcut into the given collection. */
    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            favoritesRepository.addItem(parentId = parentId, targetUri = uri, title = title)
            val folderTitle = favoriteFolders.value.firstOrNull { it.id == parentId }?.title
                ?: favoritesRepository.getNode(parentId)?.title
            val msg = if (folderTitle != null) "已加入「${folderTitle}」" else "已加入合集"
            _events.send(RemoteBrowserEvent.ShowMessage(msg))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val folder = favoritesRepository.createFolder(null, folderName)
            favoritesRepository.addItem(parentId = folder.id, targetUri = uri, title = title)
            _events.send(RemoteBrowserEvent.ShowMessage("已加入「${folder.title}」"))
        }
    }

    /** Queue a remote file for offline download; the URL is resolved later by the download engine. */
    fun enqueueDownload(entry: RemoteFileEntry) {
        val source = _state.value.source ?: return
        viewModelScope.launch {
            try {
                downloadRepository.enqueue(source.id, source.type, entry.path, entry.sizeBytes)
                _events.send(RemoteBrowserEvent.DownloadQueued)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                _events.send(RemoteBrowserEvent.ShowMessage(t.message ?: "Failed to add download"))
            }
        }
    }

    /** Queue multiple playable remote videos for offline download in one action. */
    fun enqueueDownloads(entries: List<RemoteFileEntry>) {
        val source = _state.value.source ?: return
        val targets = entries.filter { it.isPlayableVideo }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            var queued = 0
            try {
                for (entry in targets) {
                    downloadRepository.enqueue(source.id, source.type, entry.path, entry.sizeBytes)
                    queued++
                }
                if (queued > 0) {
                    _events.send(RemoteBrowserEvent.BatchDownloadQueued(queued))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                _events.send(RemoteBrowserEvent.ShowMessage(t.message ?: "Failed to add downloads"))
            }
        }
    }

    /** User pull-to-refresh: remote directory contents may have changed, re-list the current directory; keep the existing list on failure. */
    fun refreshFromUser() = refreshInternal(userInitiated = true)

        /**
     * Instant-open path: with cache, render first under the current sort (no loading flash), then refresh silently in the background; without cache, use full-screen loading.
     * Each directory switch cancels the old request first, preventing a slow request from overwriting the current directory state out of order.
     */
    private fun showCachedThenRefresh() {
        if (sourceId.isEmpty()) return
        browseJob?.cancel()
        loadMoreJob?.cancel()
        val targetPath = _state.value.currentPath
        browseJob = viewModelScope.launch {
            val cached = browseDirectory.peek(sourceId, targetPath)
            if (_state.value.currentPath != targetPath) return@launch
            if (cached != null) {
                _state.update {
                    it.copy(
                        entries = cached,
                        nextOffset = null,
                        totalCount = cached.size,
                        isLoadingMore = false,
                        isLoading = false,
                        isRefreshing = false,
                        error = null,
                    )
                }
                executeBrowse(targetPath = targetPath, userInitiated = false, silent = true)
            } else {
                executeBrowse(targetPath = targetPath, userInitiated = false, silent = false)
            }
        }
    }

    fun refresh() = refreshInternal(userInitiated = false)

    private fun refreshInternal(userInitiated: Boolean) {
        if (sourceId.isEmpty()) return
        browseJob?.cancel()
        loadMoreJob?.cancel()
        val targetPath = _state.value.currentPath
        browseJob = viewModelScope.launch {
            executeBrowse(targetPath = targetPath, userInitiated = userInitiated, silent = false)
        }
    }

    /** Server-side paging: loads the next page and appends it; ignored when there is no more, a load is in flight, or the directory changed. */
    fun loadMore() {
        val snapshot = _state.value
        val offset = snapshot.nextOffset ?: return
        if (snapshot.isLoadingMore || snapshot.isLoading) return
        if (loadMoreJob?.isActive == true) return
        val targetPath = snapshot.currentPath
        _state.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = browseDirectory.page(
                    sourceId = sourceId,
                    path = targetPath,
                    offset = offset,
                    limit = REMOTE_PAGE_SIZE,
                )
                if (_state.value.currentPath != targetPath) return@launch
                _state.update {
                    it.copy(
                        entries = it.entries + page.items,
                        nextOffset = page.nextOffset,
                        totalCount = page.totalCount ?: it.totalCount,
                        isLoadingMore = false,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                if (_state.value.currentPath != targetPath) return@launch
                val remoteError = (t as? RemoteOperationException)?.error
                    ?: RemoteError.Unknown(t.message ?: t.javaClass.simpleName)
                _state.update { it.copy(isLoadingMore = false, error = remoteError) }
            }
        }
    }

    private suspend fun executeBrowse(
        targetPath: String,
        userInitiated: Boolean,
        silent: Boolean,
    ) {
        _state.update {
            when {
                silent -> it.copy(error = null)
                userInitiated -> it.copy(isRefreshing = true, error = null)
                else -> it.copy(isLoading = true, isRefreshing = false, error = null)
            }
        }
        try {
            // Always fetch through paging: SERVER hits server-side paging, CLIENT_SLICE slices the cached listing in the default implementation,
            // so the UI behaves the same for both and neither loads the whole directory at once.
            val page = browseDirectory.page(
                sourceId = sourceId,
                path = targetPath,
                offset = 0,
                limit = REMOTE_PAGE_SIZE,
            )
            if (_state.value.currentPath != targetPath) return
            _state.update {
                it.copy(
                    entries = page.items,
                    nextOffset = page.nextOffset,
                    totalCount = page.totalCount,
                    isLoadingMore = false,
                    isLoading = false,
                    isRefreshing = false,
                    error = null,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Exception) {
            if (_state.value.currentPath != targetPath) return
            val remoteError = (t as? RemoteOperationException)?.error
                ?: RemoteError.Unknown(t.message ?: t.javaClass.simpleName)
            _state.update {
                it.copy(
                    // Pull/silent refresh failures keep the list: the directory content already in hand is still valid.
                    entries = if (userInitiated || silent) it.entries else emptyList(),
                    isLoading = false,
                    isRefreshing = false,
                    error = remoteError,
                )
            }
        }
    }

    private companion object {
        /** Page size for server-side paging. Only applies to [PagingMode.SERVER] sources. */
        const val REMOTE_PAGE_SIZE = 200

        fun sortEntries(entries: List<RemoteFileEntry>, order: RemoteSortOrder): List<RemoteFileEntry> {
            val (folders, files) = entries.partition { it.isDirectory }
            val folderComparator: Comparator<RemoteFileEntry> = when (order) {
                RemoteSortOrder.NAME_ASC, RemoteSortOrder.SIZE_ASC, RemoteSortOrder.SIZE_DESC ->
                    compareBy { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.NAME_DESC -> compareByDescending { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.LATEST_DESC -> compareByDescending { it.lastModifiedMs }
                RemoteSortOrder.LATEST_ASC -> compareBy { it.lastModifiedMs }
            }
            val fileComparator: Comparator<RemoteFileEntry> = when (order) {
                RemoteSortOrder.NAME_ASC -> compareBy { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.NAME_DESC -> compareByDescending { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.LATEST_DESC -> compareByDescending { it.lastModifiedMs }
                RemoteSortOrder.LATEST_ASC -> compareBy { it.lastModifiedMs }
                RemoteSortOrder.SIZE_DESC -> compareByDescending<RemoteFileEntry> { it.sizeBytes }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.SIZE_ASC -> compareBy<RemoteFileEntry> { it.sizeBytes }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            }
            return folders.sortedWith(folderComparator) + files.sortedWith(fileComparator)
        }
    }
}
