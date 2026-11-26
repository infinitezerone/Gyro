package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Interface contract for accessing local video media.
 *
 * Aggregates videos discovered from the system MediaStore and user-granted custom SAF folders.
 * All functions are main-safe.
 *
 * The library contents are owned here, not by whoever happens to be observing. MediaStore is
 * external data whose changes the app cannot predict, so its cache has to outlive any single
 * screen's subscription. Consumers observe [observeVideos] and ask for a rescan with
 * [requestRefresh].
 */
interface MediaRepository {
    /** Retrieves all accessible videos sorted by modification date descending. */
    suspend fun getVideos(): List<VideoMediaItem>

    /** Returns the provider's display name, or null when unavailable. Cancellation is propagated. */
    suspend fun getDisplayName(uri: Uri): String?

    /**
     * Last known library contents, or `null` while nothing has been scanned on this process.
     *
     * The `null` case is what keeps "unknown" distinguishable from "empty": a consumer must not
     * render an empty library before the first scan has actually reported one.
     */
    fun observeVideos(): StateFlow<List<VideoMediaItem>?> = MutableStateFlow(null).asStateFlow()

    /**
     * Folder names of visible items, ordered. SQL-side so a folder chip bar does not need the whole
     * library in memory to know which folders exist.
     */
    fun observeFolderNames(): Flow<List<String>> = flowOf(emptyList())

    fun observeFolderNames(includeMediaStore: Boolean): Flow<List<String>> = observeFolderNames()

    /** Per-folder totals, so folder rows do not need the whole library in memory. */
    fun observeFolderSummaries(): Flow<List<dev.gyro.core.model.MediaFolderSummary>> = flowOf(emptyList())

    fun observeFolderSummaries(includeMediaStore: Boolean): Flow<List<dev.gyro.core.model.MediaFolderSummary>> =
        observeFolderSummaries()

    /**
     * Filtered, ordered slice of the library. `limit = -1` means unbounded, which is what callers
     * want until the home screen grows real pagination.
     */
    fun observeFiltered(
        folder: String?,
        search: String,
        sort: MediaSort,
        limit: Int = -1,
        offset: Int = 0,
    ): Flow<List<VideoMediaItem>> = flowOf(emptyList())

    fun observeFiltered(
        folder: String?,
        search: String,
        sort: MediaSort,
        limit: Int = -1,
        offset: Int = 0,
        includeMediaStore: Boolean = true,
    ): Flow<List<VideoMediaItem>> = observeFiltered(folder, search, sort, limit, offset)

    /** One-shot read of a filtered window, for callers that cannot collect (playback queue). */
    suspend fun getFiltered(
        folder: String?,
        search: String,
        sort: MediaSort,
        limit: Int = -1,
    ): List<VideoMediaItem> = emptyList()

    suspend fun getFiltered(
        folder: String?,
        search: String,
        sort: MediaSort,
        limit: Int = -1,
        includeMediaStore: Boolean = true,
    ): List<VideoMediaItem> = getFiltered(folder, search, sort, limit)

    /** Total matching [observeFiltered]'s filter, independent of any page window. */
    fun observeFilteredCount(folder: String?, search: String): Flow<Int> = flowOf(0)

    fun observeFilteredCount(
        folder: String?,
        search: String,
        includeMediaStore: Boolean = true,
    ): Flow<Int> = observeFilteredCount(folder, search)

    /** Requests a rescan. Coalesced, so calling it on every trigger is safe. */
    fun requestRefresh() {}

    /** Whether a background media scan/sync is currently running. */
    fun observeIsSyncing(): StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    /** Starts a scan if the library has never been read on this process. */
    fun ensureLoaded() {}

    /**
     * Attempts to delete a video.
     *
     * Handles Scoped Storage consent dialogs on Android 10+ via [MediaDeleteResult.RequiresIntentSender].
     */
    suspend fun deleteVideo(uri: Uri): MediaDeleteResult = MediaDeleteResult.Failed("Not implemented")
}
