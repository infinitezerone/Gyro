package dev.gyro.feature.home

import android.content.IntentSender
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.AddFavoriteUseCase
import dev.gyro.core.domain.usecase.ObserveFavoritesAllUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface FolderDetailEvent {
    data class RequestDeleteConsent(val intentSender: IntentSender) : FolderDetailEvent
    data class ShowMessage(val message: String) : FolderDetailEvent
}

data class FolderDetailUiState(
    val mediaFeed: MediaFeedState = MediaFeedState.Loading,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val sortOrder: VideoSortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
)

@HiltViewModel
class FolderDetailViewModel @Inject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val mediaRepository: MediaRepository,
    private val addFavoriteUseCase: AddFavoriteUseCase,
    observeAllFavorites: ObserveFavoritesAllUseCase,
) : ViewModel() {

    private val _query = MutableStateFlow(MediaFeedQuery(hasPermission = true))
    private val _isSearching = MutableStateFlow(false)
    private val _events = MutableSharedFlow<FolderDetailEvent>()
    val events: SharedFlow<FolderDetailEvent> = _events.asSharedFlow()

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        observeAllFavorites()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val uiState: StateFlow<FolderDetailUiState> = combine(
        observeMediaFeedUseCase(_query),
        _query,
        _isSearching,
    ) { feed, query, isSearching ->
        FolderDetailUiState(
            mediaFeed = feed,
            searchQuery = query.searchQuery,
            isSearching = isSearching,
            sortOrder = query.sortOrder,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FolderDetailUiState(),
    )

    fun initFolder(folderName: String?) {
        _query.update { it.copy(selectedFolder = folderName, loadedPages = 1) }
    }

    fun setSortOrder(order: VideoSortOrder) {
        _query.update { it.copy(sortOrder = order, loadedPages = 1) }
    }

    fun loadMore() {
        _query.update { it.copy(loadedPages = it.loadedPages + 1) }
    }

    fun onSearchQueryChange(query: String) {
        _query.update { it.copy(searchQuery = query, loadedPages = 1) }
    }

    fun toggleSearch(active: Boolean) {
        _isSearching.value = active
        if (!active) {
            _query.update { it.copy(searchQuery = "") }
        }
    }

    suspend fun playbackQueue(): List<VideoMediaItem> {
        val query = _query.value
        val folders = (uiState.value.mediaFeed as? MediaFeedState.Ready)?.folders.orEmpty()
        val folder = query.selectedFolder?.takeIf { it in folders }
        return mediaRepository.getFiltered(
            folder = folder,
            search = query.searchQuery,
            sort = query.sortOrder.toMediaSort(),
            limit = (uiState.value.mediaFeed as? MediaFeedState.Ready)?.totalCount ?: -1,
        )
    }

    fun deleteVideo(item: VideoMediaItem) {
        viewModelScope.launch {
            val uri = runCatching { item.uriString.toUri() }.getOrNull() ?: return@launch
            when (val result = mediaRepository.deleteVideo(uri)) {
                is MediaDeleteResult.Deleted -> {
                    _events.emit(FolderDetailEvent.ShowMessage("已删除 \"${item.displayName}\""))
                }
                is MediaDeleteResult.RequiresIntentSender -> {
                    _events.emit(FolderDetailEvent.RequestDeleteConsent(result.intentSender))
                }
                is MediaDeleteResult.Failed -> {
                    _events.emit(FolderDetailEvent.ShowMessage(result.message ?: "删除失败"))
                }
            }
        }
    }

    fun addFavorite(uri: String, title: String, parentId: String?) {
        viewModelScope.launch {
            addFavoriteUseCase(uri, title, parentId)
            _events.emit(FolderDetailEvent.ShowMessage("已加入收藏夹"))
        }
    }

    private fun VideoSortOrder.toMediaSort(): MediaSort = when (this) {
        VideoSortOrder.DATE_MODIFIED_DESC -> MediaSort.DATE_MODIFIED_DESC
        VideoSortOrder.DATE_MODIFIED_ASC -> MediaSort.DATE_MODIFIED_ASC
        VideoSortOrder.NAME_ASC -> MediaSort.NAME_ASC
        VideoSortOrder.NAME_DESC -> MediaSort.NAME_DESC
        VideoSortOrder.SIZE_DESC -> MediaSort.SIZE_DESC
        VideoSortOrder.DURATION_DESC -> MediaSort.DURATION_DESC
    }
}
