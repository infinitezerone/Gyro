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

/** 接口默认权限流：共享同一实例，避免每次访问产生新的 [StateFlow]。 */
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
     * MediaStore 行是否计入由实现方按当前媒体权限门控（无权限时仅 SAF 目录）。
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
     * 本地媒体库权限状态（OS 授权快照 + 永久拒绝标记）的单一事实来源。
     * 实现方以 OS 自检 + 持久化状态初始化，生命周期宿主（Activity onResume）与权限弹窗回调
     * 触发刷新/结算，各页面 ViewModel 直接观察此流。
     */
    val mediaPermission: StateFlow<MediaPermissionState>
        get() = DefaultMediaPermissionState.flow

    /** 重新向 OS 查询本地媒体权限并同步 [mediaPermission]；权限变化或部分授权强制重扫时自动触发片库重扫。 */
    fun refreshMediaPermission(
        shouldShowRationale: Boolean? = null,
        forceRescanIfGranted: Boolean = false,
    ) {}

    /** 记录一次系统权限弹窗发起前的上下文快照。 */
    fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt = PermissionRequestAttempt(
        wasRequestedBefore = false,
        rationaleBefore = shouldShowRationale,
        launchElapsedMs = nowElapsedMs,
    )

    /** 结算系统权限弹窗结果、同步 [mediaPermission]，并在已授权或部分授权增选时联动重扫。 */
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
