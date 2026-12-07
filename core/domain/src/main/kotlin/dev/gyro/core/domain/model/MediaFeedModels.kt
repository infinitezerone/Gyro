package dev.gyro.core.domain.model

import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem

enum class VideoSortField {
    DATE_MODIFIED,
    NAME,
    SIZE,
    DURATION;

    fun defaultOrder(): VideoSortOrder = when (this) {
        DATE_MODIFIED -> VideoSortOrder.DATE_MODIFIED_DESC
        NAME -> VideoSortOrder.NAME_ASC
        SIZE -> VideoSortOrder.SIZE_DESC
        DURATION -> VideoSortOrder.DURATION_DESC
    }
}

/**
 * Sorting criteria for the media library list.
 */
enum class VideoSortOrder {
    DATE_MODIFIED_DESC,
    DATE_MODIFIED_ASC,
    NAME_ASC,
    NAME_DESC,
    SIZE_DESC,
    SIZE_ASC,
    DURATION_DESC,
    DURATION_ASC;

    val field: VideoSortField
        get() = when (this) {
            DATE_MODIFIED_DESC, DATE_MODIFIED_ASC -> VideoSortField.DATE_MODIFIED
            NAME_ASC, NAME_DESC -> VideoSortField.NAME
            SIZE_DESC, SIZE_ASC -> VideoSortField.SIZE
            DURATION_DESC, DURATION_ASC -> VideoSortField.DURATION
        }

    val isAscending: Boolean
        get() = when (this) {
            DATE_MODIFIED_ASC, NAME_ASC, SIZE_ASC, DURATION_ASC -> true
            DATE_MODIFIED_DESC, NAME_DESC, SIZE_DESC, DURATION_DESC -> false
        }

    fun toggleDirection(): VideoSortOrder = when (this) {
        DATE_MODIFIED_DESC -> DATE_MODIFIED_ASC
        DATE_MODIFIED_ASC -> DATE_MODIFIED_DESC
        NAME_ASC -> NAME_DESC
        NAME_DESC -> NAME_ASC
        SIZE_DESC -> SIZE_ASC
        SIZE_ASC -> SIZE_DESC
        DURATION_DESC -> DURATION_ASC
        DURATION_ASC -> DURATION_DESC
    }

    fun toMediaSort(): MediaSort = when (this) {
        DATE_MODIFIED_DESC -> MediaSort.DATE_MODIFIED_DESC
        DATE_MODIFIED_ASC -> MediaSort.DATE_MODIFIED_ASC
        NAME_ASC -> MediaSort.NAME_ASC
        NAME_DESC -> MediaSort.NAME_DESC
        SIZE_DESC -> MediaSort.SIZE_DESC
        SIZE_ASC -> MediaSort.SIZE_ASC
        DURATION_DESC -> MediaSort.DURATION_DESC
        DURATION_ASC -> MediaSort.DURATION_ASC
    }
}

data class MediaFeedQuery(
    val refreshVersion: Int = 0,
    val selectedFolder: FolderId? = null,
    val searchQuery: String = "",
    val sortOrder: VideoSortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
    /** How many [MEDIA_PAGE_SIZE] windows of the filtered result the list has asked for. */
    val loadedPages: Int = 1,
    val hiddenFolders: Set<FolderId> = emptySet(),
)

/** Rows fetched per page. Large enough that a normal library is one query, small enough to bound. */
const val MEDIA_PAGE_SIZE = 100

/**
 * What the home screen knows about the media library.
 *
 * This used to be a flat `isLoading: Boolean` next to the video lists, which made
 * `(isLoading = false, videos = empty)` carry two opposite meanings — "scanned, there is nothing"
 * and "not scanned yet". Consumers had to guess, and guessed wrong on the way back from the
 * player, which surfaced as the "no videos" placeholder flashing before the list appeared.
 * Splitting the unknown case out makes that state unrepresentable.
 */
sealed interface MediaFeedState {
    /** Nothing is known yet: no snapshot has been produced for this screen. */
    data object Loading : MediaFeedState

    /**
     * A real snapshot. An empty list here means the library really is empty.
     */
    data class Ready(
        val rawVideos: List<VideoMediaItem> = emptyList(),
        val filteredVideos: List<VideoMediaItem> = emptyList(),
        val folders: List<FolderId> = emptyList(),
        val effectiveSelectedFolder: FolderId? = null,
        val playbackMap: Map<String, PlaybackProgress> = emptyMap(),
        val sortOrder: VideoSortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
        /** Size of the whole filtered result, independent of how much is loaded. */
        val totalCount: Int = 0,
        /** True while [totalCount] is larger than the loaded window. */
        val hasMore: Boolean = false,
        /** Per-folder totals, computed in SQL: the loaded window cannot answer "how many in Movies". */
        val folderSummaries: List<MediaFolderSummary> = emptyList(),
    ) : MediaFeedState

    /** Videos before filtering, `0` while nothing is known yet. */
    val rawVideoCount: Int
        get() = (this as? Ready)?.rawVideos?.size ?: 0
}
