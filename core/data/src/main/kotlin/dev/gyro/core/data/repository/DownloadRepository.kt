package dev.gyro.core.data.repository

import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.RemoteSourceType
import kotlinx.coroutines.flow.Flow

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

    /** Drain QUEUED tasks in FIFO order. Safe to call more than once; concurrent calls serialize. */
    suspend fun runPending()

    /** Abort the in-flight transfer without changing its durable status (used on service teardown). */
    fun abortActive()
}
