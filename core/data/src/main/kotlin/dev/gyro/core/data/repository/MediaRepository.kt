package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Default interface permission flow: shares one instance to avoid creating a new [StateFlow] per access. */
private object DefaultMediaPermissionState {
    val flow = MutableStateFlow(MediaPermissionState())
}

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
     * Lightweight signal indicating whether at least one library sync has completed.
     * Avoids reading and mapping the entire video table just to leave the loading state.
     */
    fun observeHasSynced(): Flow<Boolean> =
        observeVideos().map { it != null }.distinctUntilChanged()

        /**
     * Folder names of visible items, ordered. SQL-side so a folder chip bar does not need the whole
     * library in memory to know which folders exist.
     *
     * Whether MediaStore rows count is gated by the implementor under the current media permission (SAF folders only without it).
     */
    fun observeFolderIds(): Flow<List<FolderId>> = flowOf(emptyList())

    /** Per-folder totals, so folder rows do not need the whole library in memory. */
    fun observeFolderSummaries(): Flow<List<MediaFolderSummary>> = flowOf(emptyList())

    /**
     * Filtered, ordered slice of the library. `limit = -1` means unbounded, which is what callers
     * want until the home screen grows real pagination.
     */
    fun observeFiltered(
        folder: FolderId?,
        search: String,
        sort: MediaSort,
        limit: Int = -1,
        offset: Int = 0,
        excludedFolders: Set<FolderId> = emptySet(),
    ): Flow<List<VideoMediaItem>> = flowOf(emptyList())

    /** One-shot read of a filtered window, for callers that cannot collect (playback queue). */
    suspend fun getFiltered(
        folder: FolderId?,
        search: String,
        sort: MediaSort,
        limit: Int = -1,
        excludedFolders: Set<FolderId> = emptySet(),
    ): List<VideoMediaItem> = emptyList()

    /** Total matching [observeFiltered]'s filter, independent of any page window. */
    fun observeFilteredCount(
        folder: FolderId?,
        search: String,
        excludedFolders: Set<FolderId> = emptySet(),
    ): Flow<Int> = flowOf(0)

    /** Requests a rescan. Coalesced, so calling it on every trigger is safe. */
    fun requestRefresh() {}

        /**
     * Single source of truth for local media permission state (OS grant snapshot + permanently-denied flag).
     * Implementors initialize from the OS self-check plus persisted state; the lifecycle host (Activity onResume) and permission dialog callbacks
     * trigger refresh/settle, and every screen ViewModel observes this flow directly.
     */
    val mediaPermission: StateFlow<MediaPermissionState>
        get() = DefaultMediaPermissionState.flow

    /** Re-queries the OS for local media permission and syncs [mediaPermission]; automatically triggers a library rescan on permission changes or forced partial-grant rescans. */
    fun refreshMediaPermission(
        shouldShowRationale: Boolean? = null,
        forceRescanIfGranted: Boolean = false,
    ) {}

    /** Records a context snapshot before a system permission dialog is shown. */
    fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt = PermissionRequestAttempt(
        wasRequestedBefore = false,
        rationaleBefore = shouldShowRationale,
        launchElapsedMs = nowElapsedMs,
    )

    /** Resolves a system permission dialog result, syncs [mediaPermission], and triggers a rescan when granted or when partial selection grows. */
    fun resolveMediaPermissionRequest(
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome = PermissionRequestOutcome(
        state = mediaPermission.value,
        shouldOpenSettings = false,
    )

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
