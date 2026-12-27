package dev.gyro.player.service

import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask

/** Summary snapshot for active download notification rendering. */
internal data class ActiveDownloadNotificationSummary(
    val activeTasks: List<DownloadTask>,
    val downloadingCount: Int,
    val queuedCount: Int,
    val progressPercent: Int?,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
)

/** Newly completed or failed task events accumulated during one runner session. */
internal data class DownloadResultSummary(
    val completedCount: Int,
    val lastCompletedName: String?,
    val failedCount: Int,
    val lastFailedName: String?,
    val lastFailedError: String?,
) {
    val hasNewCompleted: Boolean get() = completedCount > 0
    val hasNewFailed: Boolean get() = failedCount > 0
}

/**
 * Tracks multi-task progress speed/ETA and terminal status transitions for download notifications.
 *
 * The first snapshot after [reset] seeds known statuses so historical COMPLETED/FAILED rows in
 * the database never fire duplicate notifications when a new job or service starts.
 */
internal class DownloadNotificationTracker(
    private val nanoTimeProvider: () -> Long = { System.nanoTime() },
) {
    private var initialized = false
    private val lastStatusById = HashMap<String, DownloadStatus>()
    private val speedSamples = HashMap<String, SpeedSample>()

    private var completedCount = 0
    private var lastCompletedName: String? = null
    private var failedCount = 0
    private var lastFailedName: String? = null
    private var lastFailedError: String? = null

    fun reset() {
        initialized = false
        lastStatusById.clear()
        speedSamples.clear()
        completedCount = 0
        lastCompletedName = null
        failedCount = 0
        lastFailedName = null
        lastFailedError = null
    }

    /** Records a task snapshot and returns newly emitted terminal transitions (if any). */
    fun onTasksUpdated(tasks: List<DownloadTask>): DownloadResultSummary {
        var newCompleted = false
        var newFailed = false
        if (!initialized) {
            for (task in tasks) {
                lastStatusById[task.id] = task.status
            }
            initialized = true
            return DownloadResultSummary(0, null, 0, null, null)
        }
        val currentIds = HashSet<String>(tasks.size)
        for (task in tasks) {
            currentIds += task.id
            val previous = lastStatusById[task.id]
            val wasInFlight = previous == null ||
                previous == DownloadStatus.QUEUED ||
                previous == DownloadStatus.DOWNLOADING
            if (wasInFlight && task.status == DownloadStatus.COMPLETED) {
                completedCount++
                lastCompletedName = task.fileName
                newCompleted = true
            } else if (wasInFlight && task.status == DownloadStatus.FAILED) {
                failedCount++
                lastFailedName = task.fileName
                lastFailedError = task.errorMessage?.takeIf { it.isNotBlank() }
                newFailed = true
            }
            lastStatusById[task.id] = task.status
        }
        lastStatusById.keys.retainAll(currentIds)
        return DownloadResultSummary(
            completedCount = if (newCompleted) completedCount else 0,
            lastCompletedName = if (newCompleted) lastCompletedName else null,
            failedCount = if (newFailed) failedCount else 0,
            lastFailedName = if (newFailed) lastFailedName else null,
            lastFailedError = if (newFailed) lastFailedError else null,
        )
    }

    /** Computes aggregate progress, speed, and ETA across active tasks. */
    fun summarizeActive(tasks: List<DownloadTask>): ActiveDownloadNotificationSummary {
        val active = tasks.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        val downloading = active.filter { it.status == DownloadStatus.DOWNLOADING }
        val queuedCount = active.size - downloading.size
        val now = nanoTimeProvider()
        val liveIds = HashSet<String>(downloading.size)
        var totalSpeed = 0L
        var totalRemainingForEta = 0L
        var allDownloadingKnowTotal = downloading.isNotEmpty()

        for (task in downloading) {
            liveIds += task.id
            if (task.totalBytes <= 0L) {
                allDownloadingKnowTotal = false
            } else {
                totalRemainingForEta += (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)
            }
            val sample = speedSamples[task.id]
            if (sample == null) {
                speedSamples[task.id] = SpeedSample(task.downloadedBytes, now, 0L)
                continue
            }
            val elapsedNanos = now - sample.nanos
            if (elapsedNanos < MIN_SAMPLE_NANOS) {
                totalSpeed += sample.lastBytesPerSec
                continue
            }
            val speed = if (elapsedNanos > MAX_SAMPLE_NANOS) {
                0L
            } else {
                val delta = (task.downloadedBytes - sample.bytes).coerceAtLeast(0L)
                val instant = (delta * 1_000_000_000.0 / elapsedNanos).toLong()
                if (sample.lastBytesPerSec > 0L && instant > 0L) {
                    (sample.lastBytesPerSec * 0.6 + instant * 0.4).toLong()
                } else {
                    instant
                }
            }
            speedSamples[task.id] = SpeedSample(task.downloadedBytes, now, speed)
            totalSpeed += speed
        }
        speedSamples.keys.retainAll(liveIds)

        val progressPercent = computeAggregatePercent(downloading)
        val etaSeconds = if (allDownloadingKnowTotal && totalSpeed > 0L) {
            totalRemainingForEta / totalSpeed
        } else {
            null
        }
        return ActiveDownloadNotificationSummary(
            activeTasks = active,
            downloadingCount = downloading.size,
            queuedCount = queuedCount,
            progressPercent = progressPercent,
            bytesPerSecond = totalSpeed,
            etaSeconds = etaSeconds,
        )
    }

    private fun computeAggregatePercent(downloading: List<DownloadTask>): Int? {
        if (downloading.isEmpty()) return null
        val known = downloading.filter { it.totalBytes > 0L }
        if (known.isEmpty()) return null
        return if (known.size == downloading.size) {
            val total = known.sumOf { it.totalBytes }
            val done = known.sumOf { it.downloadedBytes.coerceIn(0L, it.totalBytes) }
            if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else null
        } else {
            val avg = known.map { it.progressFraction ?: 0f }.average()
            (avg * 100.0).toInt().coerceIn(0, 100)
        }
    }

    private data class SpeedSample(
        val bytes: Long,
        val nanos: Long,
        val lastBytesPerSec: Long,
    )

    private companion object {
        const val MIN_SAMPLE_NANOS = 400_000_000L
        const val MAX_SAMPLE_NANOS = 10_000_000_000L
    }
}
