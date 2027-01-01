package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.VideoMediaItem
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/**
 * Builds the complete continuous playback queue for the current list context (home / folder detail / search).
 *
 * The queue itself is filtered for hidden folders and ordered at the SQL layer, sharing one source of truth with the list;
 * when all pages are loaded it reuses `readyFeed.filteredVideos` directly to avoid extra queries.
 */
class GetPlaybackQueueUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
) {
    suspend operator fun invoke(
        selectedFolder: FolderId?,
        searchQuery: String,
        sortOrder: VideoSortOrder,
        readyFeed: MediaFeedState.Ready?,
    ): List<VideoMediaItem> {
        val folders = readyFeed?.folders.orEmpty()
        val folder = selectedFolder?.takeIf { it in folders }
        if (readyFeed != null &&
            !readyFeed.hasMore &&
            readyFeed.effectiveSelectedFolder == folder &&
            readyFeed.sortOrder == sortOrder
        ) {
            return readyFeed.filteredVideos
        }
        val excludedFolders = if (folder == null) {
            settingsRepository.settings.first().hiddenFolders
        } else {
            emptySet()
        }
        return mediaRepository.getFiltered(
            folder = folder,
            search = searchQuery,
            sort = sortOrder.toMediaSort(),
            limit = readyFeed?.totalCount ?: -1,
            excludedFolders = excludedFolders,
        )
    }
}
