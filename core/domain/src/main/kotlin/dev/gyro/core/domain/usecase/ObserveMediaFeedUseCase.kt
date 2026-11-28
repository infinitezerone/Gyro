package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.domain.model.MEDIA_PAGE_SIZE
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.MediaSort
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Single-method UseCase turning [MediaRepository]'s cached library into the state the home screen
 * renders, merged with playback progress and narrowed by the selected folder and search query.
 *
 * This class no longer scans storage. MediaStore is external data: its owner ([MediaRepository])
 * keeps the cache and decides when it is stale (provider observer, generation check), while this
 * use case only reacts to the inputs it actually owns — permission, manual refresh, granted
 * folders, folder selection and the search query. That keeps "revisiting the screen" from being a
 * reason to query the media provider.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveMediaFeedUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val historyRepository: PlaybackHistoryRepository,
) {
    operator fun invoke(queryFlow: Flow<MediaFeedQuery>): Flow<MediaFeedState> = flow {
        val triggerFlow = combine(
            queryFlow.map { it.hasPermission to it.refreshVersion }.distinctUntilChanged(),
            customFolderRepository.savedFolderUris.distinctUntilChanged(),
        ) { (hasPermission, refreshVersion), customUris ->
            Triple(hasPermission, refreshVersion, customUris)
        }.distinctUntilChanged()

        // First read of the library on this process; later triggers mean a scan input changed.
        mediaRepository.ensureLoaded()

        coroutineScope {
            launch {
                triggerFlow.drop(1).collect { mediaRepository.requestRefresh() }
            }

            val hasPermissionFlow = queryFlow
                .map { it.hasPermission }
                .distinctUntilChanged()

            val hiddenFoldersFlow = queryFlow
                .map { it.hiddenFolders }
                .distinctUntilChanged()

            val folderNamesFlow = combine(
                hasPermissionFlow.flatMapLatest { hasPerm ->
                    mediaRepository.observeFolderNames(includeMediaStore = hasPerm)
                },
                hiddenFoldersFlow,
            ) { folders, hidden ->
                if (hidden.isEmpty()) folders else folders.filterNot { it in hidden }
            }.distinctUntilChanged()

            val folderSummariesFlow = combine(
                hasPermissionFlow.flatMapLatest { hasPerm ->
                    mediaRepository.observeFolderSummaries(includeMediaStore = hasPerm)
                },
                hiddenFoldersFlow,
            ) { summaries, hidden ->
                if (hidden.isEmpty()) summaries else summaries.filterNot { it.folderName in hidden }
            }.distinctUntilChanged()

            // The selected folder can disappear (its last file was deleted, a SAF grant was revoked).
            // Validating it against the live folder list before it reaches SQL keeps a stale
            // selection from filtering the whole library down to nothing.
            val effectiveQuery = combine(
                queryFlow,
                folderNamesFlow,
            ) { query, folders ->
                query.copy(selectedFolder = query.selectedFolder?.takeIf { it in folders })
            }.distinctUntilChanged()

            val windowQuery = effectiveQuery
                .map { Triple(it.selectedFolder, it.searchQuery, it.hasPermission) }
                .distinctUntilChanged()

            // Each result is shipped together with the request that produced it. Combining the rows
            // with the *current* query instead let the new folder select one frame before SQL
            // answered, so entering a folder briefly rendered the previous list under the new header.
            val filteredFlow = effectiveQuery
                .map {
                    WindowRequest(
                        folder = it.selectedFolder,
                        search = it.searchQuery,
                        sort = it.sortOrder,
                        loadedPages = it.loadedPages,
                        includeMediaStore = it.hasPermission,
                    )
                }
                .distinctUntilChanged()
                .flatMapLatest { request ->
                    mediaRepository.observeFiltered(
                        folder = request.folder,
                        search = request.search,
                        sort = request.sort.toMediaSort(),
                        limit = MEDIA_PAGE_SIZE * request.loadedPages,
                        offset = 0,
                        includeMediaStore = request.includeMediaStore,
                    ).map { rows -> request to rows }
                }

            val totalFlow = windowQuery
                .flatMapLatest { (folder, search, includeMediaStore) ->
                    mediaRepository.observeFilteredCount(folder, search, includeMediaStore)
                }

            val feedFlow = combine(
                mediaRepository.observeVideos(),
                filteredFlow,
                totalFlow,
                combine(folderSummariesFlow, folderNamesFlow, ::Pair),
                hiddenFoldersFlow,
            ) { videos, window, total, (folderSummaries, folderNames), hiddenFolders ->
                val (request, filtered) = window
                if (videos == null) {
                    // Nothing scanned yet: report "unknown" rather than an empty library.
                    null
                } else {
                    val visibleFiltered = if (request.folder == null && hiddenFolders.isNotEmpty()) {
                        filtered.filterNot { it.folderName in hiddenFolders }
                    } else {
                        filtered
                    }
                    val visibleTotal = if (request.folder == null && hiddenFolders.isNotEmpty()) {
                        if (request.search.isBlank()) {
                            folderSummaries.sumOf { it.videoCount }
                        } else if (total <= filtered.size) {
                            visibleFiltered.size
                        } else {
                            (total - (filtered.size - visibleFiltered.size)).coerceAtLeast(visibleFiltered.size)
                        }
                    } else {
                        total
                    }
                    MediaFeedState.Ready(
                        // The loaded window doubles as the playback queue: both describe "what the
                        // user is looking at", and growing the page is what extends either.
                        rawVideos = visibleFiltered,
                        filteredVideos = visibleFiltered,
                        folders = folderNames,
                        effectiveSelectedFolder = request.folder,
                        sortOrder = request.sort,
                        totalCount = visibleTotal,
                        hasMore = visibleTotal > visibleFiltered.size,
                        folderSummaries = folderSummaries,
                    )
                }
            }.distinctUntilChanged()

            emitAll(
                combine(
                    feedFlow,
                    historyRepository.progressMap.distinctUntilChanged(),
                ) { feed, progressMap ->
                    feed?.copy(playbackMap = progressMap) ?: MediaFeedState.Loading
                }
            )
        }
    }
}

/** Everything that decides which rows come back; used to keep page growth from restarting queries. */
private data class WindowRequest(
    val folder: String?,
    val search: String,
    val sort: VideoSortOrder,
    val loadedPages: Int,
    val includeMediaStore: Boolean,
)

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
