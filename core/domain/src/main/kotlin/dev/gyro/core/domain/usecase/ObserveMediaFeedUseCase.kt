package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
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

            // The selected folder can disappear (its last file was deleted, a SAF grant was revoked).
            // Validating it against the live folder list before it reaches SQL keeps a stale
            // selection from filtering the whole library down to nothing.
            val effectiveQuery = combine(
                queryFlow,
                mediaRepository.observeFolderNames(),
            ) { query, folders ->
                query.copy(selectedFolder = query.selectedFolder?.takeIf { it in folders })
            }.distinctUntilChanged()

            val filteredFlow = effectiveQuery
                .map { Triple(it.selectedFolder, it.searchQuery, it.sortOrder) }
                .distinctUntilChanged()
                .flatMapLatest { (folder, search, sort) ->
                    mediaRepository.observeFiltered(folder, search, sort.toMediaSort())
                }

            val feedFlow = combine(
                mediaRepository.observeVideos(),
                filteredFlow,
                effectiveQuery,
            ) { videos, filtered, query ->
                if (videos == null) {
                    // Nothing scanned yet: report "unknown" rather than an empty library.
                    null
                } else {
                    MediaFeedState.Ready(
                        rawVideos = videos,
                        filteredVideos = filtered,
                        folders = videos.map { it.folderName }.distinct().sorted(),
                        effectiveSelectedFolder = query.selectedFolder,
                        sortOrder = query.sortOrder,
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

private fun VideoSortOrder.toMediaSort(): MediaSort = when (this) {
    VideoSortOrder.DATE_MODIFIED_DESC -> MediaSort.DATE_MODIFIED_DESC
    VideoSortOrder.DATE_MODIFIED_ASC -> MediaSort.DATE_MODIFIED_ASC
    VideoSortOrder.NAME_ASC -> MediaSort.NAME_ASC
    VideoSortOrder.NAME_DESC -> MediaSort.NAME_DESC
    VideoSortOrder.SIZE_DESC -> MediaSort.SIZE_DESC
    VideoSortOrder.DURATION_DESC -> MediaSort.DURATION_DESC
}
