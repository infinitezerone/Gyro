package dev.gyro.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.media.MediaFeedQueryState
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.navigation.SearchScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
sealed interface SearchResults {
    /** 本地片库：目录命中 + 视频命中（沿用 `MediaFeedState` 的分页与播放进度）。 */
    data class Local(
        val selectedFolder: FolderId? = null,
        val mediaFeed: MediaFeedState = MediaFeedState.Loading,
        val matchingFolders: List<MediaFolderSummary> = emptyList(),
    ) : SearchResults

    /** 网络域：已配置的远程源 + 已记录的网络流。 */
    data class Network(
        val sources: List<RemoteSource> = emptyList(),
        val streams: List<PlaybackProgress> = emptyList(),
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
    val query: String = "",
    val recentSearches: List<String> = emptyList(),
    val results: SearchResults = SearchResults.Local(),
)

/**
 * 统一搜索 ViewModel：按 [scope] 只订阅本域的数据源。
 *
 * 三个域共用同一份搜索词与最近搜索历史；本地域额外维护目录范围（`FolderId`）与分页，
 * 网络/播单域是纯内存过滤，命中即全量返回。
 */
@HiltViewModel(assistedFactory = SearchViewModel.Factory::class)
class SearchViewModel @AssistedInject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
    private val favoritesRepository: FavoritesRepository,
    private val remoteSourceRepository: RemoteSourceRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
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

    private val queryText = MutableStateFlow("")
    private val _events = MutableSharedFlow<SearchUiEvent>()
    val events: SharedFlow<SearchUiEvent> = _events.asSharedFlow()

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
        SearchScope.NETWORK -> networkStateFlow()
        SearchScope.PLAYLIST -> playlistStateFlow()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SearchUiState(
            scope = scope,
            results = SearchResults.Local(selectedFolder = initialFolder),
        ),
    )

    private fun localStateFlow(
        observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    ): Flow<SearchUiState> {
        val state = requireNotNull(queryState) { "local search requires a MediaFeedQueryState" }
        return combine(
            observeMediaFeedUseCase(state.flow),
            state.flow,
            queryText,
            recentSearches,
        ) { feed, query, typed, recent ->
            val trimmed = typed.trim()
            val ready = feed as? MediaFeedState.Ready
            val matchingFolders = if (query.selectedFolder == null && trimmed.isNotEmpty() && ready != null) {
                ready.folderSummaries.filter { it.folderName.contains(trimmed, ignoreCase = true) }
            } else {
                emptyList()
            }
            SearchUiState(
                scope = scope,
                query = typed,
                recentSearches = recent,
                results = SearchResults.Local(
                    selectedFolder = query.selectedFolder,
                    mediaFeed = feed,
                    matchingFolders = matchingFolders,
                ),
            )
        }
    }

    private fun networkStateFlow(): Flow<SearchUiState> = combine(
        remoteSourceRepository.observeSources(),
        playbackHistoryRepository.recentHistory.map { list -> list.filter { it.isNetworkStream } },
        queryText,
        recentSearches,
    ) { sources, streams, typed, recent ->
        val trimmed = typed.trim()
        SearchUiState(
            scope = scope,
            query = typed,
            recentSearches = recent,
            results = SearchResults.Network(
                sources = if (trimmed.isEmpty()) {
                    emptyList()
                } else {
                    sources.filter { it.matches(trimmed) }
                },
                streams = if (trimmed.isEmpty()) {
                    emptyList()
                } else {
                    streams.filter { it.matches(trimmed) }
                },
            ),
        )
    }

    private fun playlistStateFlow(): Flow<SearchUiState> = combine(
        favoritesRepository.observeAll(),
        queryText,
        recentSearches,
    ) { all, typed, recent ->
        val trimmed = typed.trim()
        SearchUiState(
            scope = scope,
            query = typed,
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

    fun onQueryChange(newQuery: String) {
        queryText.value = newQuery
        queryState?.setSearchQuery(newQuery)
    }

    fun selectFolder(folder: FolderId?) {
        queryState?.selectFolder(folder)
    }

    fun submitSearch(keyword: String = queryText.value) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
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
                _events.emit(SearchUiEvent.ActionFeedback(outcome))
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
            _events.emit(SearchUiEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.emit(SearchUiEvent.ActionFeedback(outcome))
        }
    }
}

/** 远程源命中：名称、主机、共享名与账号都可作为检索线索。 */
private fun RemoteSource.matches(query: String): Boolean =
    name.contains(query, ignoreCase = true) ||
        host.contains(query, ignoreCase = true) ||
        share.contains(query, ignoreCase = true) ||
        username.contains(query, ignoreCase = true)

/** 网络流命中：标题与链接都可检索（无标题时链接就是唯一标识）。 */
private fun PlaybackProgress.matches(query: String): Boolean =
    title.contains(query, ignoreCase = true) || uriString.contains(query, ignoreCase = true)
