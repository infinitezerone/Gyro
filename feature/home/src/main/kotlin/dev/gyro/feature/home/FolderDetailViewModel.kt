package dev.gyro.feature.home

import android.content.IntentSender
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.FolderViewMode
import dev.gyro.feature.home.component.folderReadableLabel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val viewMode: FolderViewMode = FolderViewMode.LIST,
)

@HiltViewModel(assistedFactory = FolderDetailViewModel.Factory::class)
class FolderDetailViewModel @AssistedInject constructor(
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val subtitleRepository: SubtitleRepository,
    private val favoritesRepository: FavoritesRepository,
    private val settingsRepository: SettingsRepository,
    @Assisted val folderName: String?,
) : ViewModel() {

    private val initialSettings = settingsRepository.currentSettings
    private val initialSortOrder = initialSettings?.let { parseVideoSortOrder(it.folderDetailSortOrder) }
        ?: VideoSortOrder.DATE_MODIFIED_DESC
    private val initialViewMode = initialSettings?.let {
        FolderViewMode.fromSettingsValue(it.folderDetailViewMode, FolderViewMode.LIST)
    } ?: FolderViewMode.LIST

    private val queryState = MediaFeedQueryState(
        scope = viewModelScope,
        settingsRepository = settingsRepository,
        mediaPermission = mediaRepository.mediaPermission,
        initialFolder = folderName,
        started = SharingStarted.Eagerly,
        persistedSortOrder = settingsRepository.settings.map { parseVideoSortOrder(it.folderDetailSortOrder) },
        initialSortOrder = initialSortOrder,
    )
    private val viewModeFlow = settingsRepository.settings
        .map { FolderViewMode.fromSettingsValue(it.folderDetailViewMode, FolderViewMode.LIST) }
        .distinctUntilChanged()
    private val _isSearching = MutableStateFlow(false)
    private val _events = MutableSharedFlow<FolderDetailEvent>()
    val events: SharedFlow<FolderDetailEvent> = _events.asSharedFlow()

    @AssistedFactory
    interface Factory {
        fun create(folderName: String?): FolderDetailViewModel
    }

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    val uiState: StateFlow<FolderDetailUiState> = combine(
        observeMediaFeedUseCase(queryState.flow),
        queryState.flow,
        _isSearching,
        viewModeFlow,
    ) { feed, query, isSearching, viewMode ->
        FolderDetailUiState(
            mediaFeed = feed,
            searchQuery = query.searchQuery,
            isSearching = isSearching,
            sortOrder = query.sortOrder,
            viewMode = viewMode,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = FolderDetailUiState(
            sortOrder = initialSortOrder,
            viewMode = initialViewMode,
        ),
    )

    /**
     * 标题用的可读名。[folderName] 装的其实是文件夹身份（`ms:` 相对路径 / SAF document id），
     * 直接显示会露出内部标识，所以从该身份对应的条目反查目录名。
     */
    val displayName: StateFlow<String?> = uiState.map { state ->
        if (folderName == null) {
            null
        } else {
            val sample = (state.mediaFeed as? MediaFeedState.Ready)?.rawVideos?.firstOrNull()
            folderReadableLabel(folderName, sample?.folderName)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = folderReadableLabel(folderName, null),
    )

    val subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage> = combine(
        queryState.flow.map { it.selectedFolder }.distinctUntilChanged(),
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

    fun refreshMedia() {
        mediaRepository.requestRefresh()
    }

    fun setSortOrder(order: VideoSortOrder) {
        queryState.resetPages()
        viewModelScope.launch {
            settingsRepository.setFolderDetailSortOrder(order.name)
        }
    }

    fun setViewMode(mode: FolderViewMode) {
        viewModelScope.launch {
            settingsRepository.setFolderDetailViewMode(mode.toSettingsValue())
        }
    }

    fun loadMore() {
        queryState.loadMore()
    }

    fun onSearchQueryChange(query: String) {
        queryState.setSearchQuery(query)
    }

    fun toggleSearch(active: Boolean) {
        _isSearching.value = active
        if (!active) {
            queryState.setSearchQuery("", resetPages = false)
        }
    }

    suspend fun playbackQueue(): List<VideoMediaItem> {
        val query = queryState.current
        val folders = (uiState.value.mediaFeed as? MediaFeedState.Ready)?.folders.orEmpty()
        val folder = query.selectedFolder?.takeIf { it in folders }
        val hiddenFolders = if (folder == null) {
            settingsRepository.settings.first().hiddenFolders
        } else {
            emptySet()
        }
        val limit = if (hiddenFolders.isNotEmpty()) {
            -1
        } else {
            (uiState.value.mediaFeed as? MediaFeedState.Ready)?.totalCount ?: -1
        }
        val result = mediaRepository.getFiltered(
            folder = folder,
            search = query.searchQuery,
            sort = uiState.value.sortOrder.toMediaSort(),
            limit = limit,
        )
        return if (hiddenFolders.isNotEmpty()) {
            result.filterNot { it.folderId in hiddenFolders }
        } else {
            result
        }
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

    fun addFavorite(uri: String, title: String, parentId: String) {
        viewModelScope.launch {
            favoritesRepository.addItem(parentId = parentId, targetUri = uri, title = title)
            val folderTitle = favoriteFolders.value.firstOrNull { it.id == parentId }?.title
                ?: favoritesRepository.getNode(parentId)?.title
            val msg = if (folderTitle != null) "已加入「${folderTitle}」" else "已加入合集"
            _events.emit(FolderDetailEvent.ShowMessage(msg))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val folder = favoritesRepository.createFolder(null, folderName)
            favoritesRepository.addItem(parentId = folder.id, targetUri = uri, title = title)
            _events.emit(FolderDetailEvent.ShowMessage("已加入「${folder.title}」"))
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

private fun parseVideoSortOrder(raw: String): VideoSortOrder =
    VideoSortOrder.entries.firstOrNull { it.name == raw } ?: VideoSortOrder.DATE_MODIFIED_DESC
