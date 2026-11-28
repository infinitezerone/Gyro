package dev.gyro.feature.home

import android.content.Context
import android.content.IntentSender
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.designsystem.component.readMediaPermission
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.AddFavoriteUseCase
import dev.gyro.core.domain.usecase.ObserveFavoritesAllUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SearchUiEvent {
    data class RequestDeleteConsent(val intentSender: IntentSender) : SearchUiEvent
    data class ShowMessage(val message: String) : SearchUiEvent
}

data class SearchUiState(
    val query: String = "",
    val selectedFolder: String? = null,
    val recentSearches: List<String> = emptyList(),
    val mediaFeed: MediaFeedState = MediaFeedState.Loading,
    val matchingFolders: List<MediaFolderSummary> = emptyList(),
)

@HiltViewModel(assistedFactory = SearchViewModel.Factory::class)
class SearchViewModel @AssistedInject constructor(
    @ApplicationContext context: Context,
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
    private val addFavoriteUseCase: AddFavoriteUseCase,
    observeAllFavorites: ObserveFavoritesAllUseCase,
    @Assisted val initialFolder: String?,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(initialFolder: String?): SearchViewModel
    }

    private val _query = MutableStateFlow(
        MediaFeedQuery(
            selectedFolder = initialFolder,
            hasPermission = readMediaPermission(context).granted,
        )
    )
    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    private val _events = MutableSharedFlow<SearchUiEvent>()
    val events: SharedFlow<SearchUiEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.hiddenFolders to it.recentSearchQueries }
                .distinctUntilChanged()
                .collect { (hidden, recent) ->
                    _recentSearches.value = recent
                    _query.update { it.copy(hiddenFolders = hidden) }
                }
        }
    }

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        observeAllFavorites()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val uiState: StateFlow<SearchUiState> = combine(
        observeMediaFeedUseCase(_query),
        _query,
        _recentSearches,
    ) { feed, query, recent ->
        val trimmed = query.searchQuery.trim()
        val ready = feed as? MediaFeedState.Ready
        val matchingFolders = if (query.selectedFolder == null && trimmed.isNotEmpty() && ready != null) {
            ready.folderSummaries.filter { it.folderName.contains(trimmed, ignoreCase = true) }
        } else {
            emptyList()
        }
        SearchUiState(
            query = query.searchQuery,
            selectedFolder = query.selectedFolder,
            recentSearches = recent,
            mediaFeed = feed,
            matchingFolders = matchingFolders,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SearchUiState(selectedFolder = initialFolder),
    )

    fun onQueryChange(newQuery: String) {
        _query.update { it.copy(searchQuery = newQuery, loadedPages = 1) }
    }

    fun selectFolder(folder: String?) {
        _query.update { it.copy(selectedFolder = folder, loadedPages = 1) }
    }

    fun submitSearch(keyword: String = _query.value.searchQuery) {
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

    fun updateMediaPermission(hasMediaPermission: Boolean) {
        _query.update { current ->
            if (current.hasPermission == hasMediaPermission) {
                current
            } else {
                current.copy(hasPermission = hasMediaPermission, loadedPages = 1)
            }
        }
    }

    fun refreshMedia() {
        mediaRepository.requestRefresh()
    }

    fun loadMore() {
        _query.update { it.copy(loadedPages = it.loadedPages + 1) }
    }

    suspend fun playbackQueue(): List<VideoMediaItem> {
        val ready = uiState.value.mediaFeed as? MediaFeedState.Ready
        if (ready != null && !ready.hasMore) {
            return ready.filteredVideos
        }
        val q = _query.value
        val folders = ready?.folders.orEmpty()
        val folder = q.selectedFolder?.takeIf { it in folders }
        return mediaRepository.getFiltered(
            folder = folder,
            search = q.searchQuery,
            sort = q.sortOrder.toMediaSort(),
            limit = ready?.totalCount ?: -1,
            includeMediaStore = q.hasPermission,
        )
    }

    fun deleteVideo(item: VideoMediaItem) {
        viewModelScope.launch {
            val uri = runCatching { item.uriString.toUri() }.getOrNull() ?: return@launch
            when (val result = mediaRepository.deleteVideo(uri)) {
                is MediaDeleteResult.Deleted -> {
                    _events.emit(SearchUiEvent.ShowMessage("已删除 \"${item.displayName}\""))
                }
                is MediaDeleteResult.RequiresIntentSender -> {
                    _events.emit(SearchUiEvent.RequestDeleteConsent(result.intentSender))
                }
                is MediaDeleteResult.Failed -> {
                    _events.emit(SearchUiEvent.ShowMessage(result.message ?: "删除失败"))
                }
            }
        }
    }

    fun addFavorite(uri: String, title: String, parentId: String?) {
        viewModelScope.launch {
            addFavoriteUseCase(uri, title, parentId)
            _events.emit(SearchUiEvent.ShowMessage("已加入合集"))
        }
    }

    private fun VideoSortOrder.toMediaSort(): MediaSort = when (this) {
        VideoSortOrder.DATE_MODIFIED_DESC -> MediaSort.DATE_MODIFIED_DESC
        VideoSortOrder.DATE_MODIFIED_ASC -> MediaSort.DATE_MODIFIED_ASC
        VideoSortOrder.NAME_ASC -> MediaSort.NAME_ASC
        VideoSortOrder.NAME_DESC -> MediaSort.NAME_DESC
        VideoSortOrder.SIZE_DESC -> MediaSort.SIZE_DESC
        VideoSortOrder.SIZE_ASC -> MediaSort.SIZE_ASC
        VideoSortOrder.DURATION_DESC -> MediaSort.DURATION_DESC
        VideoSortOrder.DURATION_ASC -> MediaSort.DURATION_ASC
    }
}
