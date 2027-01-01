package dev.gyro.feature.library

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.EmbeddedSubtitleExporter
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.domain.media.MediaFeedQueryState
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.EmbeddedSubtitleTrack
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.FolderViewMode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface FolderDetailEvent {
    data class ActionFeedback(val outcome: MediaItemActionOutcome) : FolderDetailEvent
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
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    private val mediaItemActions: ManageMediaItemActionsUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val subtitleRepository: SubtitleRepository,
    private val favoritesRepository: FavoritesRepository,
    private val settingsRepository: SettingsRepository,
    private val embeddedSubtitleExporter: EmbeddedSubtitleExporter? = null,
    @Assisted val folderId: FolderId?,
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
        initialFolder = folderId,
        started = SharingStarted.Eagerly,
        persistedSortOrder = settingsRepository.settings.map { parseVideoSortOrder(it.folderDetailSortOrder) },
        initialSortOrder = initialSortOrder,
    )
    private val viewModeFlow = settingsRepository.settings
        .map { FolderViewMode.fromSettingsValue(it.folderDetailViewMode, FolderViewMode.LIST) }
        .distinctUntilChanged()
    private val _isSearching = MutableStateFlow(false)
    private val _events = Channel<FolderDetailEvent>(Channel.BUFFERED)
    val events: Flow<FolderDetailEvent> = _events.receiveAsFlow()

    @AssistedFactory
    interface Factory {
        fun create(folderId: FolderId?): FolderDetailViewModel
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
        observeMediaFeedUseCase(queryState.flow, includeFolderSummaries = false),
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
     * Readable name for the title. [folderId] is the strongly typed folder identity (`ms:` relative path / SAF document id);
     * showing it directly would leak internal identifiers, so the leaf directory name is looked up from the items under that identity.
     */
    val displayName: StateFlow<String?> = uiState.map { state ->
        if (folderId == null) {
            null
        } else {
            val sample = (state.mediaFeed as? MediaFeedState.Ready)?.rawVideos?.firstOrNull()
            folderReadableLabel(folderId.value, sample?.folderName)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = folderReadableLabel(folderId?.value, null),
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
                _events.send(FolderDetailEvent.ShowMessage(successMessage))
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
        return getPlaybackQueueUseCase(
            selectedFolder = query.selectedFolder,
            searchQuery = query.searchQuery,
            sortOrder = uiState.value.sortOrder,
            readyFeed = uiState.value.mediaFeed as? MediaFeedState.Ready,
        )
    }

    fun deleteVideo(item: VideoMediaItem) {
        viewModelScope.launch {
            mediaItemActions.deleteVideo(item)?.let { outcome ->
                _events.send(FolderDetailEvent.ActionFeedback(outcome))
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
            _events.send(FolderDetailEvent.ActionFeedback(outcome))
        }
    }

    fun addFavoriteToNewFolder(uri: String, title: String, folderName: String) {
        viewModelScope.launch {
            val outcome = mediaItemActions.addFavoriteToNewFolder(uri, title, folderName)
            _events.send(FolderDetailEvent.ActionFeedback(outcome))
        }
    }

    suspend fun listEmbeddedTextSubtitles(uri: Uri): List<EmbeddedSubtitleTrack> =
        embeddedSubtitleExporter?.listTextSubtitleTracks(uri).orEmpty()

    suspend fun exportEmbeddedSubtitle(
        mediaUri: Uri,
        track: EmbeddedSubtitleTrack,
        preferAss: Boolean,
        targetUri: Uri,
    ): Int = embeddedSubtitleExporter?.exportTrackToUri(mediaUri, track, preferAss, targetUri) ?: 0
}

private fun parseVideoSortOrder(raw: String): VideoSortOrder =
    VideoSortOrder.entries.firstOrNull { it.name == raw } ?: VideoSortOrder.DATE_MODIFIED_DESC
