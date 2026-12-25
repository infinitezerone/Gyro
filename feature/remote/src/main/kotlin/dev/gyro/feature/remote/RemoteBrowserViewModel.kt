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

/** 远程目录列表排序；文件夹恒在文件之前，目录内按所选序排列。 */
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
    /** 目录栈：栈顶为当前目录；根目录为空栈。 */
    val pathStack: List<String> = emptyList(),
    val entries: List<RemoteFileEntry> = emptyList(),
    val isLoading: Boolean = false,
    /** 用户下拉刷新进行中：列表保持可见，刷新交给下拉指示器表达。 */
    val isRefreshing: Boolean = false,
    val error: RemoteError? = null,
    val sortOrder: RemoteSortOrder = RemoteSortOrder.NAME_ASC,
    val videoOnly: Boolean = false,
    /** 已提交的搜索词，[filteredEntries] 只认它。 */
    val committedSearchQuery: String = "",
    val isSearching: Boolean = false,
    /** 服务端分页：下一页的起始偏移；null 表示没有更多。 */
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

    /** 面包屑显示的路径标签。 */
    val pathLabel: String
        get() = if (pathStack.isEmpty()) "/" else "/" + pathStack.joinToString("/") { it.trim('/') }

    /** 面包屑展示用的逐层目录名列表。 */
    val breadcrumbSegments: List<String>
        get() = pathStack.map { it.trim('/').substringAfterLast('/') }

    /** 当前目录名（顶栏标题用；根目录回退为来源名）。 */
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

    /** 与 [browseJob] 分开：翻页不能取消正在进行的目录刷新，反之亦然。 */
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
            // 持续观察服务器配置变更：编辑返回自动重拉；若来源被删除则自动退出浏览页。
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

    /** 收藏夹目录快捷方式直达：把初始路径展开成完整目录栈。 */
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

    /** 面包屑快捷跳转：[depth] 为 0 表示根目录，正整数表示保留栈底前 [depth] 层。 */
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
     * 只更新输入框草稿，过滤发生在 [submitSearch]。
     * 清空输入例外：清空等于撤销搜索，列表必须立刻回到当前目录全量。
     */
    fun onSearchQueryChange(query: String) {
        if (searchQueryState.text.toString() != query) {
            searchQueryState.setTextAndPlaceCursorAtEnd(query)
        }
        if (query.isBlank()) {
            _state.update { it.copy(committedSearchQuery = "") }
        }
    }

    /** 提交当前草稿；空草稿不改变已提交的结果。 */
    fun submitSearch() {
        val trimmed = searchQueryState.text.toString().trim()
        if (trimmed.isNotEmpty()) {
            _state.update { it.copy(committedSearchQuery = trimmed) }
        }
    }

    /** 切换排序：写入设置并由状态流即时重排（不必重新请求远端）。 */
    fun setSortOrder(order: RemoteSortOrder) {
        viewModelScope.launch {
            settingsRepository.setRemoteBrowserSortOrder(order.toSettingsValue())
        }
    }

    fun toggleVideoOnly() {
        _state.update { it.copy(videoOnly = !it.videoOnly) }
    }

    /** 收藏远程视频或目录快捷方式到指定合集。 */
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
            } catch (t: Throwable) {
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
            } catch (t: Throwable) {
                _events.send(RemoteBrowserEvent.ShowMessage(t.message ?: "Failed to add downloads"))
            }
        }
    }

    /** 用户下拉刷新：远端目录内容可能已变化，重列当前目录；失败时保留现有列表。 */
    fun refreshFromUser() = refreshInternal(userInitiated = true)

    /**
     * 秒开路径：有缓存先按当前排序规则渲染（不闪加载态），随后后台静默刷新；无缓存才走全屏加载。
     * 每次切换目录先取消旧请求，防止慢请求乱序覆盖当前目录状态。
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

    /** 服务端分页：加载下一页并追加到当前列表。无更多、已在加载或目录已切换时直接忽略。 */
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
            } catch (t: Throwable) {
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
            // 统一走分页取数：SERVER 命中服务端分页，CLIENT_SLICE 由默认实现对缓存做切片，
            // 两种来源的 UI 行为一致，都不再一次性载入整个目录。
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
        } catch (t: Throwable) {
            if (_state.value.currentPath != targetPath) return
            val remoteError = (t as? RemoteOperationException)?.error
                ?: RemoteError.Unknown(t.message ?: t.javaClass.simpleName)
            _state.update {
                it.copy(
                    // 下拉/静默刷新失败不清空列表——用户手里已有的目录内容仍然有效。
                    entries = if (userInitiated || silent) it.entries else emptyList(),
                    isLoading = false,
                    isRefreshing = false,
                    error = remoteError,
                )
            }
        }
    }

    private companion object {
        /** 服务端分页的单页条数。仅对 [PagingMode.SERVER] 的来源生效。 */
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
