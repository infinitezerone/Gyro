package dev.gyro.feature.home

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.designsystem.component.readMediaPermission
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.model.contentUri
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

@HiltViewModel(assistedFactory = FolderDetailViewModel.Factory::class)
class FolderDetailViewModel @AssistedInject constructor(
    @ApplicationContext context: Context,
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val subtitleRepository: SubtitleRepository,
    private val addFavoriteUseCase: AddFavoriteUseCase,
    private val settingsRepository: SettingsRepository,
    observeAllFavorites: ObserveFavoritesAllUseCase,
    @Assisted val folderName: String?,
) : ViewModel() {

    init {
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.hiddenFolders }
                .distinctUntilChanged()
                .collect { hidden ->
                    _query.update { it.copy(hiddenFolders = hidden) }
                }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(folderName: String?): FolderDetailViewModel
    }

    private val _query = MutableStateFlow(
        MediaFeedQuery(
            selectedFolder = folderName,
            hasPermission = readMediaPermission(context).granted,
        )
    )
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
        started = SharingStarted.Eagerly,
        initialValue = FolderDetailUiState(),
    )

    val subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage> = combine(
        _query.map { it.selectedFolder }.distinctUntilChanged(),
        uiState.map { (it.mediaFeed as? MediaFeedState.Ready)?.rawVideos?.firstOrNull()?.uriString }.distinctUntilChanged(),
        customFolderRepository.savedFolderUris,
    ) { selectedFolder, sampleUriString, _ ->
        selectedFolder to sampleUriString
    }.map { (selectedFolder, sampleUriString) ->
        if (selectedFolder == null || sampleUriString.isNullOrBlank()) {
            SubtitleFolderCoverage(isCovered = true)
        } else {
            val uri = runCatching { sampleUriString.toUri() }.getOrNull()
                ?: return@map SubtitleFolderCoverage(isCovered = true)
            subtitleRepository.inspectSubtitleFolderCoverage(uri)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubtitleFolderCoverage(isCovered = true),
    )

    fun authorizeSubtitleFolder(treeUri: Uri, successMessage: String) {
        viewModelScope.launch {
            if (customFolderRepository.addFolder(treeUri)) {
                mediaRepository.requestRefresh()
                _events.emit(FolderDetailEvent.ShowMessage(successMessage))
            }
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
            includeMediaStore = query.hasPermission,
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
            _events.emit(FolderDetailEvent.ShowMessage("已加入合集"))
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
