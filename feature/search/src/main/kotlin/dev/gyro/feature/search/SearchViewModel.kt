package dev.gyro.feature.search

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.media.MediaFeedQueryState
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.navigation.SearchScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface SearchUiEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : SearchUiEvent
    data class ShowMessage(val message: String) : SearchUiEvent
}

/**
 * 搜索页结果集：每个搜索域只产出自己那一种，页面按 [SearchScope] 分支渲染。
 *
 * 搜索域由进入时的入口决定（首页本地 / 网络 / 播单 / 文件夹内部），页面内不提供切换，
 * 因此不需要一个能把多源结果揉在一起的通用模型。
 */
data class SearchFolderFacet(
    val folderId: FolderId,
    val folderName: String,
    val matchCount: Int,
)

sealed interface SearchResults {
    /** 本地片库：目录命中 + 视频命中（沿用 `MediaFeedState` 的分页与播放进度）。 */
    data class Local(
        val selectedFolder: FolderId? = null,
        val selectedFolderName: String? = null,
        val mediaFeed: MediaFeedState = MediaFeedState.Loading,
        val matchingFolders: List<MediaFolderSummary> = emptyList(),
        val matchingDownloads: List<DownloadTask> = emptyList(),
        val resultFolderFacets: List<SearchFolderFacet> = emptyList(),
        val totalUnfilteredCount: Int = 0,
    ) : SearchResults

    /** 播单域：收藏夹/播单里命中的目录与条目；[allNodes] 用于构造同目录播放队列。 */
    data class Playlist(
        val nodes: List<FavoriteNode> = emptyList(),
        val childCounts: Map<String, Int> = emptyMap(),
        val allNodes: List<FavoriteNode> = emptyList(),
    ) : SearchResults
}

data class SearchUiState(
    val scope: SearchScope = SearchScope.LOCAL,
    /** 已提交的搜索词，结果与历史面板的显隐都由它决定。 */
    val query: String = "",
    val recentSearches: List<String> = emptyList(),
    val results: SearchResults = SearchResults.Local(),
)

/**
 * 统一搜索 ViewModel：按 [scope] 只订阅本域的数据源。
 *
 * 两个域共用同一份搜索词与最近搜索历史；本地域额外维护目录范围（`FolderId`）与分页，
 * 播单域是纯内存过滤，命中即全量返回。
 */
@HiltViewModel(assistedFactory = SearchViewModel.Factory::class)
class SearchViewModel @AssistedInject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
    private val favoritesRepository: FavoritesRepository,
    private val downloadRepository: DownloadRepository,
    @Assisted val initialFolder: FolderId?,
    @Assisted val scope: SearchScope,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(initialFolder: FolderId?, scope: SearchScope): SearchViewModel
    }

    /** 本地域才有分页与目录范围；其它域不创建它，避免白订阅媒体库。 */
    private val queryState: MediaFeedQueryState? = if (scope == SearchScope.LOCAL) {
        MediaFeedQueryState(
            scope = viewModelScope,
            settingsRepository = settingsRepository,
            mediaPermission = mediaRepository.mediaPermission,
            initialFolder = initialFolder,
            started = SharingStarted.Eagerly,
        )
    } else {
        null
    }

    val searchQueryState: TextFieldState = TextFieldState()
    private val committedQuery = MutableStateFlow("")
    private val _events = Channel<SearchUiEvent>(Channel.BUFFERED)
    val events: Flow<SearchUiEvent> = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            snapshotFlow { searchQueryState.text.isBlank() }
                .distinctUntilChanged()
                .collect { blank ->
                    if (blank) {
                        committedQuery.value = ""
                        queryState?.setSearchQuery("")
                    }
                }
        }
    }

    private val recentSearches: Flow<List<String>> = settingsRepository.settings
        .map { it.recentSearchQueries }
        .distinctUntilChanged()

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val uiState: StateFlow<SearchUiState> = when (scope) {
        SearchScope.LOCAL -> localStateFlow(observeMediaFeedUseCase)
        SearchScope.PLAYLIST -> playlistStateFlow()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SearchUiState(
            scope = scope,
            results = SearchResults.Local(
                selectedFolder = initialFolder,
                selectedFolderName = initialFolder?.let { resolveFolderLabel(it, null) },
            ),
        ),
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun localStateFlow(
        observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    ): Flow<SearchUiState> {
        val state = requireNotNull(queryState) { "local search requires a MediaFeedQueryState" }
        var cachedFacetQuery = ""
        var cachedFacets: List<SearchFolderFacet> = emptyList()
        var cachedUnfilteredTotal = 0

        val feedFlow: Flow<MediaFeedState> = committedQuery.flatMapLatest { committed ->
            if (committed.isBlank()) {
                flowOf(MediaFeedState.Loading)
            } else {
                observeMediaFeedUseCase(
                    state.flow.filter { it.searchQuery == committed },
                    includeFolderSummaries = true,
                ).onStart { emit(MediaFeedState.Loading) }
            }
        }
        return combine(
            feedFlow,
            state.flow,
            committedQuery,
            recentSearches,
            downloadRepository.observeTasks(),
        ) { feed, query, committed, recent, downloads ->
            val trimmed = committed.trim()
            val ready = feed as? MediaFeedState.Ready
            if (trimmed != cachedFacetQuery) {
                cachedFacetQuery = trimmed
                cachedFacets = emptyList()
                cachedUnfilteredTotal = 0
            }
            if (trimmed.isNotEmpty() && query.selectedFolder == null && ready != null) {
                val sampleNames = HashMap<FolderId, String>()
                val counts = HashMap<FolderId, Int>()
                for (video in ready.filteredVideos) {
                    val fid = video.typedFolderId
                    counts[fid] = (counts[fid] ?: 0) + 1
                    if (!sampleNames.containsKey(fid) && video.folderName.isNotBlank()) {
                        sampleNames[fid] = video.folderName
                    }
                }
                cachedFacets = counts.entries
                    .map { (fid, count) ->
                        SearchFolderFacet(
                            folderId = fid,
                            folderName = resolveFolderLabel(fid, sampleNames[fid]),
                            matchCount = count,
                        )
                    }
                    .sortedByDescending { it.matchCount }
                cachedUnfilteredTotal = ready.totalCount
            }
            val selectedFolderName = query.selectedFolder?.let { folder ->
                val hint = cachedFacets.firstOrNull { it.folderId == folder }?.folderName
                    ?: ready?.filteredVideos?.firstOrNull()?.folderName
                resolveFolderLabel(folder, hint)
            }
            val matchingFolders = if (query.selectedFolder == null && trimmed.isNotEmpty() && ready != null) {
                ready.folderSummaries.filter { it.folderName.contains(trimmed, ignoreCase = true) }
            } else {
                emptyList()
            }
            val matchingDownloads = if (query.selectedFolder == null && trimmed.isNotEmpty()) {
                downloads.filter { task ->
                    task.status == DownloadStatus.COMPLETED &&
                        !task.localPath.isNullOrBlank() &&
                        task.fileName.contains(trimmed, ignoreCase = true)
                }
            } else {
                emptyList()
            }
            SearchUiState(
                scope = scope,
                query = committed,
                recentSearches = recent,
                results = SearchResults.Local(
                    selectedFolder = query.selectedFolder,
                    selectedFolderName = selectedFolderName,
                    mediaFeed = feed,
                    matchingFolders = matchingFolders,
                    matchingDownloads = matchingDownloads,
                    resultFolderFacets = cachedFacets,
                    totalUnfilteredCount = cachedUnfilteredTotal,
                ),
            )
        }
    }

    private fun playlistStateFlow(): Flow<SearchUiState> = combine(
        favoritesRepository.observeAll(),
        committedQuery,
        recentSearches,
    ) { all, committed, recent ->
        val trimmed = committed.trim()
        SearchUiState(
            scope = scope,
            query = committed,
            recentSearches = recent,
            results = SearchResults.Playlist(
                nodes = if (trimmed.isEmpty()) {
                    emptyList()
                } else {
                    all.filter { node ->
                        node.title.contains(trimmed, ignoreCase = true) ||
                            (!node.isFolder && node.targetUri.contains(trimmed, ignoreCase = true))
                    }
                },
                childCounts = all.mapNotNull { it.parentId }.groupingBy { it }.eachCount(),
                allNodes = all,
            ),
        )
    }

    /**
     * 只更新输入框草稿。过滤发生在 [submitSearch]，所以逐键输入不会重建结果列表；
     * 唯一例外是清空：清空等于撤销搜索，必须立刻回到全量，否则列表会停在上一词的结果上。
     */
    fun onQueryChange(newQuery: String) {
        if (searchQueryState.text.toString() != newQuery) {
            searchQueryState.setTextAndPlaceCursorAtEnd(newQuery)
        }
        if (newQuery.isBlank()) {
            committedQuery.value = ""
            queryState?.setSearchQuery("")
        }
    }

    fun selectFolder(folder: FolderId?) {
        queryState?.selectFolder(folder)
    }

    fun submitSearch(keyword: String = searchQueryState.text.toString()) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        queryState?.setSearchQuery(trimmed)
        committedQuery.value = trimmed
        viewModelScope.launch {
            settingsRepository.addSearchHistory(trimmed)
        }
    }

    fun removeRecentSearch(keyword: String) {
        viewModelScope.launch {
            settingsRepository.removeSearchHistory(keyword)
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            settingsRepository.clearSearchHistory()
        }
    }

    fun refreshMedia() {
        mediaRepository.requestRefresh()
    }

    fun loadMore() {
        queryState?.loadMore()
    }

    suspend fun playbackQueue(): List<VideoMediaItem> {
        val state = queryState ?: return emptyList()
        val query = state.current
        val local = uiState.value.results as? SearchResults.Local
        return getPlaybackQueueUseCase(
            selectedFolder = query.selectedFolder,
            searchQuery = query.searchQuery,
            sortOrder = query.sortOrder,
            readyFeed = local?.mediaFeed as? MediaFeedState.Ready,
        )
    }

    fun deleteVideo(item: VideoMediaItem) {
        viewModelScope.launch {
            mediaItemActions.deleteVideo(item)?.let { outcome ->
                _events.send(SearchUiEvent.ActionFeedback(outcome))
            }
        }
    }

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavorite(
                uri = uri,
                title = title,
                parentId = parentId,
                cachedFolders = favoriteFolders.value,
            )
            _events.send(SearchUiEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.send(SearchUiEvent.ActionFeedback(outcome))
        }
    }
}

private fun resolveFolderLabel(folderId: FolderId, sampleName: String?): String {
    if (!sampleName.isNullOrBlank()) return sampleName
    val stripped = folderId.value
        .removePrefix("ms:")
        .removePrefix("legacy:")
        .removePrefix("saf:")
        .trimEnd('/')
    return stripped.split('/', ':').lastOrNull { it.isNotBlank() } ?: stripped
}
