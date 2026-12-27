package dev.gyro.player.service

import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask

/**
 * Tracks network bytes transferred during a single [DownloadJobService] execution.
 *
 * The first snapshot after [reset] seeds baselines for all existing tasks so historical completed
 * tasks and previously downloaded bytes of resumed tasks are excluded. Subsequent snapshots add
 * only positive deltas; brand-new active/completed tasks added during this job start from zero.
 */
internal class DownloadJobTransferTracker {

    private var initialized = false
    private val baselineByTaskId = HashMap<String, Long>()
    private var transferredTotal = 0L

    fun reset() {
        initialized = false
        baselineByTaskId.clear()
        transferredTotal = 0L
    }

    fun record(tasks: List<DownloadTask>): Long {
        if (!initialized) {
            for (task in tasks) {
                baselineByTaskId[task.id] = task.downloadedBytes.coerceAtLeast(0L)
            }
            initialized = true
            return 0L
        }
        for (task in tasks) {
            val current = task.downloadedBytes.coerceAtLeast(0L)
            val previous = baselineByTaskId[task.id]
            if (previous == null) {
                val shouldCountFromZero =
                    task.status != DownloadStatus.PAUSED && task.status != DownloadStatus.FAILED
                if (shouldCountFromZero) {
                    transferredTotal += current
                }
            } else if (current >= previous) {
                transferredTotal += current - previous
            }
            baselineByTaskId[task.id] = current
        }
        return transferredTotal
    }
}
