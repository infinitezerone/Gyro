package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.domain.model.MEDIA_PAGE_SIZE
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Single-method UseCase turning [MediaRepository]'s cached library into the state the home screen
 * renders, merged with playback progress and narrowed by the selected folder and search query.
 *
 * This class no longer scans storage. MediaStore is external data: its owner ([MediaRepository])
 * keeps the cache, gates MediaStore rows on the media permission itself, and decides when it is
 * stale (provider observer, generation check), while this use case only reacts to the inputs it
 * actually owns — manual refresh, granted folders, folder selection and the search query. That
 * keeps "revisiting the screen" from being a reason to query the media provider.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveMediaFeedUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val historyRepository: PlaybackHistoryRepository,
) {
    operator fun invoke(
        queryFlow: Flow<MediaFeedQuery>,
        includeFolderSummaries: Boolean = true,
    ): Flow<MediaFeedState> = flow {
        val triggerFlow = combine(
            queryFlow.map { it.refreshVersion }.distinctUntilChanged(),
            customFolderRepository.savedFolderUris.distinctUntilChanged(),
        ) { refreshVersion, customUris -> refreshVersion to customUris }
            .distinctUntilChanged()

        // First read of the library on this process; later triggers mean a scan input changed.
        mediaRepository.ensureLoaded()

        coroutineScope {
            launch {
                triggerFlow.drop(1).collect { mediaRepository.requestRefresh() }
            }

            val hiddenFoldersFlow = queryFlow.map { it.hiddenFolders }.distinctUntilChanged()
            val folderNamesFlow = observeVisibleFolders(hiddenFoldersFlow)
            val folderSummariesFlow = if (includeFolderSummaries) {
                observeVisibleFolderSummaries(hiddenFoldersFlow)
            } else {
                flowOf(emptyList())
            }

            // The selected folder can disappear (its last file was deleted, a SAF grant was revoked).
            // Validating it against the live folder list before it reaches SQL keeps a stale
            // selection from filtering the whole library down to nothing.
            val effectiveQuery = combine(queryFlow, folderNamesFlow) { query, folders ->
                query.copy(selectedFolder = query.selectedFolder?.takeIf { it in folders })
            }.distinctUntilChanged()

            val feedFlow = buildReadyFeedFlow(
                effectiveQuery = effectiveQuery,
                folderNamesFlow = folderNamesFlow,
                folderSummariesFlow = folderSummariesFlow,
                includeFolderSummaries = includeFolderSummaries,
            )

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

    private fun observeVisibleFolders(hiddenFoldersFlow: Flow<Set<FolderId>>): Flow<List<FolderId>> =
        combine(mediaRepository.observeFolderIds(), hiddenFoldersFlow) { folders, hidden ->
            if (hidden.isEmpty()) folders else folders.filterNot { it in hidden }
        }.distinctUntilChanged()

    private fun observeVisibleFolderSummaries(
        hiddenFoldersFlow: Flow<Set<FolderId>>,
    ): Flow<List<MediaFolderSummary>> =
        combine(mediaRepository.observeFolderSummaries(), hiddenFoldersFlow) { summaries, hidden ->
            if (hidden.isEmpty()) summaries else summaries.filterNot { it.folderId in hidden }
        }.distinctUntilChanged()

    private fun buildReadyFeedFlow(
        effectiveQuery: Flow<MediaFeedQuery>,
        folderNamesFlow: Flow<List<FolderId>>,
        folderSummariesFlow: Flow<List<MediaFolderSummary>>,
        includeFolderSummaries: Boolean,
    ): Flow<MediaFeedState.Ready?> {
        val windowQuery = effectiveQuery
            .map { Triple(it.selectedFolder, it.searchQuery, it.hiddenFolders) }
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
                    hiddenFolders = it.hiddenFolders,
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
                    excludedFolders = if (request.folder == null) request.hiddenFolders else emptySet(),
                ).map { rows -> request to rows }
            }

        val totalFlow = windowQuery.flatMapLatest { (folder, search, hidden) ->
            mediaRepository.observeFilteredCount(
                folder = folder,
                search = search,
                excludedFolders = if (folder == null) hidden else emptySet(),
            )
        }

        val hasScannedFlow = mediaRepository.observeHasSynced()
            .distinctUntilChanged()

        return combine(
            hasScannedFlow,
            filteredFlow,
            totalFlow,
            combine(folderSummariesFlow, folderNamesFlow, ::Pair),
        ) { hasScanned, window, total, (folderSummaries, folderNames) ->
            val (request, filtered) = window
            if (!hasScanned) {
                // Nothing scanned yet: report "unknown" rather than an empty library.
                null
            } else {
                val effectiveTotal = if (
                    includeFolderSummaries &&
                    request.folder == null &&
                    request.search.isBlank()
                ) {
                    folderSummaries.sumOf { it.videoCount }
                } else {
                    total
                }
                MediaFeedState.Ready(
                    // The loaded window doubles as the playback queue: both describe "what the
                    // user is looking at", and growing the page is what extends either.
                    rawVideos = filtered,
                    filteredVideos = filtered,
                    folders = folderNames,
                    effectiveSelectedFolder = request.folder,
                    sortOrder = request.sort,
                    totalCount = effectiveTotal,
                    hasMore = effectiveTotal > filtered.size,
                    folderSummaries = folderSummaries,
                )
            }
        }.distinctUntilChanged()
    }
}

/** Everything that decides which rows come back; used to keep page growth from restarting queries. */
private data class WindowRequest(
    val folder: FolderId?,
    val search: String,
    val sort: VideoSortOrder,
    val loadedPages: Int,
    val hiddenFolders: Set<FolderId>,
)
