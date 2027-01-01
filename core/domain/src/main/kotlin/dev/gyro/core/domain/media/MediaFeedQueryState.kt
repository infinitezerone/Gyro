package dev.gyro.core.domain.media

import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.FolderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Declaratively manages media list query conditions and paging windows:
 * hidden folders and permission snapshot changes are derived by combining/folding flows, avoiding imperative writes back to StateFlow in ViewModel.init.
 */
class MediaFeedQueryState(
    scope: CoroutineScope,
    settingsRepository: SettingsRepository,
    mediaPermission: StateFlow<MediaPermissionState>,
    initialFolder: FolderId? = null,
    started: SharingStarted = SharingStarted.Eagerly,
    persistedSortOrder: Flow<VideoSortOrder>? = null,
    initialSortOrder: VideoSortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
) {
    private enum class PageAction { RESET, NEXT }

    private val _baseQuery = MutableStateFlow(
        MediaFeedQuery(selectedFolder = initialFolder, sortOrder = initialSortOrder),
    )
    private val pageActions = Channel<PageAction>(Channel.UNLIMITED)

    private val loadedPages = merge(
        pageActions.receiveAsFlow(),
        mediaPermission
            .map { it.snapshot }
            .distinctUntilChanged()
            .drop(1)
            .map { PageAction.RESET },
    ).runningFold(1) { pages, action ->
        when (action) {
            PageAction.RESET -> 1
            PageAction.NEXT -> pages + 1
        }
    }.distinctUntilChanged()

    private val hiddenFolders = settingsRepository.settings
        .map { it.hiddenFolders }
        .distinctUntilChanged()

    private val externalSortOrder = (persistedSortOrder?.map<VideoSortOrder, VideoSortOrder?> { it } ?: flowOf(null))
        .distinctUntilChanged()

    val flow: StateFlow<MediaFeedQuery> = combine(
        _baseQuery,
        loadedPages,
        hiddenFolders,
        externalSortOrder,
    ) { query, pages, hidden, externalSort ->
        query.copy(
            loadedPages = pages,
            hiddenFolders = hidden,
            sortOrder = externalSort ?: query.sortOrder,
        )
    }.stateIn(
        scope = scope,
        started = started,
        initialValue = MediaFeedQuery(
            selectedFolder = initialFolder,
            sortOrder = initialSortOrder,
        ),
    )

    val current: MediaFeedQuery get() = _baseQuery.value

    fun refresh() {
        _baseQuery.update { it.copy(refreshVersion = it.refreshVersion + 1) }
    }

    fun selectFolder(folder: FolderId?) {
        _baseQuery.update { it.copy(selectedFolder = folder) }
        pageActions.trySend(PageAction.RESET)
    }

    fun setSortOrder(order: VideoSortOrder) {
        _baseQuery.update { it.copy(sortOrder = order) }
        pageActions.trySend(PageAction.RESET)
    }

    fun resetPages() {
        pageActions.trySend(PageAction.RESET)
    }

    fun setSearchQuery(query: String, resetPages: Boolean = true) {
        _baseQuery.update { it.copy(searchQuery = query) }
        if (resetPages) {
            pageActions.trySend(PageAction.RESET)
        }
    }

    fun loadMore() {
        pageActions.trySend(PageAction.NEXT)
    }
}
