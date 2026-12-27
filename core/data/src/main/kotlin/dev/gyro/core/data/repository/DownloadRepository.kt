package dev.gyro.core.data.repository

import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.RemoteSourceType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Offline download queue. Orchestration lives here in :core:data beside its repository and task
 * state machine; :core:domain is only for cross-repository playback/session coordination.
 */
interface DownloadRepository {

    fun observeTasks(): Flow<List<DownloadTask>>

    suspend fun getTask(id: String): DownloadTask?

    /**
     * Adds a task for the stable remote reference. A completed/active duplicate is returned as-is;
     * a failed duplicate is re-queued.
     */
    suspend fun enqueue(
        sourceId: String,
        sourceType: RemoteSourceType,
        path: String,
        totalBytes: Long,
    ): DownloadTask

    /**
     * Adds a direct HTTP(S) URL task (an M3U entry). The URL itself is persisted as the source of
     * truth and is not re-resolved from the M3U; if it expires the task fails and can be retried.
     * Non-sensitive headers (User-Agent, Referer...) are stored as plain JSON, while Cookie /
     * Authorization headers go to a separate encrypted column.
     */
    suspend fun enqueueUrl(
        url: String,
        displayName: String,
        totalBytes: Long = -1L,
        headers: Map<String, String> = emptyMap(),
    ): DownloadTask

    /**
     * Probes an HLS `.m3u8` URL to distinguish VOD single-bitrate, multi-variant Master Playlist,
     * live streams, and unsupported DRM encryption before enqueueing.
     */
    suspend fun probeHlsUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): HlsProbeResult = HlsProbeResult.Failed("HLS download is not supported")

    /**
     * Enqueues an HLS VOD URL using [url] as the canonical task key (for duplicate checks and
     * offline playback lookup), optionally persisting a chosen [variantUrl] sidecar.
     */
    suspend fun enqueueHlsUrl(
        url: String,
        variantUrl: String? = null,
        displayName: String,
        estimatedBytes: Long = -1L,
        headers: Map<String, String> = emptyMap(),
        replaceExisting: Boolean = false,
    ): DownloadTask = enqueueUrl(
        url = url,
        displayName = displayName,
        totalBytes = estimatedBytes,
        headers = headers,
    )

    suspend fun pause(id: String)

    /** Re-queues a PAUSED or FAILED task and asks the platform scheduler to run again. */
    suspend fun resume(id: String)

    suspend fun remove(id: String)

    /**
     * Converts tasks left DOWNLOADING by a dead process back to QUEUED and schedules the service.
     * No-op while a queue loop is already running in this process. Returns the recovered count.
     */
    suspend fun recoverInterrupted(): Int

    /**
     * Same DOWNLOADING -> QUEUED recovery as [recoverInterrupted], but never asks the platform
     * scheduler for a runner. Used by an already-running service/job before it drains the queue,
     * so recovery cannot re-enter the scheduler that started it.
     */
    suspend fun requeueInterrupted(): Int

    suspend fun hasActiveDownloads(): Boolean

    /**
     * Returns the verified local file path for a completed offline copy matching [uriString]
     * (either a `remote://` reference or a direct HTTP(S) URL), or `null` if unavailable.
     */
    suspend fun findCompletedLocalPath(uriString: String): String? = null

    /**
     * Copies a completed offline download into the public `Downloads/Gyro` folder so users can
     * share or manage it outside the app. Returns the exported file name on success.
     */
    suspend fun exportToPublicDownloads(id: String): Result<String> =
        Result.failure(UnsupportedOperationException("Public export not supported"))

    /** Returns `(bytes, fileCount)` occupied under the private offline downloads directory. */
    fun measureOfflineUsage(): Pair<Long, Int> = 0L to 0

    /** Returns available free bytes on the filesystem backing offline downloads. */
    suspend fun measureAvailableBytes(): Long = 0L

    /** Drain QUEUED tasks in FIFO order. Safe to call more than once; concurrent calls serialize. */
    suspend fun runPending()

    /** Abort the in-flight transfer without changing its durable status (used on service teardown). */
    fun abortActive()

    /** Emits when the platform refuses to schedule a background download job. */
    val scheduleFailures: Flow<Unit>
        get() = emptyFlow()

    /** Returns whether the active network connection is metered (e.g. cellular). */
    fun isNetworkMetered(): Boolean = false

    /** Re-evaluates scheduling and active downloads after user download settings change. */
    fun onDownloadPolicyChanged() {}
}
