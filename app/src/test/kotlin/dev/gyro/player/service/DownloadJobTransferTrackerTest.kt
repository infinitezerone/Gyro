package dev.gyro.player.service

import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadJobTransferTrackerTest {

    private fun task(
        id: String,
        status: DownloadStatus,
        downloadedBytes: Long,
        totalBytes: Long = 10_000L,
    ) = DownloadTask(
        id = id,
        sourceId = "src",
        sourceKind = DownloadSourceKind.WEBDAV,
        path = "/$id.mp4",
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = status,
        localPath = null,
        errorMessage = null,
        createdAtMs = 0L,
        updatedAtMs = 0L,
        completedAtMs = if (status == DownloadStatus.COMPLETED) 1L else null,
    )

    @Test
    fun excludesHistoricalCompletedAndResumedBaselineBytes() {
        val tracker = DownloadJobTransferTracker()

        val initial = listOf(
            task("done-old", DownloadStatus.COMPLETED, downloadedBytes = 50_000L),
            task("resumed", DownloadStatus.QUEUED, downloadedBytes = 2_000L),
            task("paused-old", DownloadStatus.PAUSED, downloadedBytes = 10_000L),
        )
        assertEquals(0L, tracker.record(initial))

        val step1 = listOf(
            task("done-old", DownloadStatus.COMPLETED, downloadedBytes = 50_000L),
            task("resumed", DownloadStatus.DOWNLOADING, downloadedBytes = 2_500L),
            task("paused-old", DownloadStatus.PAUSED, downloadedBytes = 10_000L),
        )
        assertEquals(500L, tracker.record(step1))

        val step2 = listOf(
            task("done-old", DownloadStatus.COMPLETED, downloadedBytes = 50_000L),
            task("resumed", DownloadStatus.COMPLETED, downloadedBytes = 10_000L),
            task("paused-old", DownloadStatus.PAUSED, downloadedBytes = 10_000L),
        )
        assertEquals(8_000L, tracker.record(step2))
    }

    @Test
    fun countsNewTaskEnqueuedDuringJobEvenIfFirstSeenMidTransfer() {
        val tracker = DownloadJobTransferTracker()
        assertEquals(0L, tracker.record(emptyList()))

        val newMidTransfer = listOf(
            task("new-1", DownloadStatus.DOWNLOADING, downloadedBytes = 1_500L),
        )
        assertEquals(1_500L, tracker.record(newMidTransfer))

        val completed = listOf(
            task("new-1", DownloadStatus.COMPLETED, downloadedBytes = 4_000L),
        )
        assertEquals(4_000L, tracker.record(completed))
    }

    @Test
    fun handlesTaskRestartFromZeroAndTaskDeletionWithoutDroppingTotal() {
        val tracker = DownloadJobTransferTracker()
        assertEquals(
            0L,
            tracker.record(listOf(task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 3_000L))),
        )
        assertEquals(
            2_000L,
            tracker.record(listOf(task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 5_000L))),
        )
        // Remote file changed -> restarted from 0, now at 400 bytes
        assertEquals(
            2_000L,
            tracker.record(listOf(task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 400L))),
        )
        assertEquals(
            2_600L,
            tracker.record(listOf(task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 1_000L))),
        )
        // Deleted task must not decrease already reported total
        assertEquals(2_600L, tracker.record(emptyList()))
    }

    @Test
    fun resetClearsPriorJobState() {
        val tracker = DownloadJobTransferTracker()
        assertEquals(0L, tracker.record(emptyList()))
        assertEquals(
            1_000L,
            tracker.record(listOf(task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 1_000L))),
        )

        tracker.reset()
        assertEquals(
            0L,
            tracker.record(listOf(task("a", DownloadStatus.QUEUED, downloadedBytes = 1_000L))),
        )
        assertEquals(
            500L,
            tracker.record(listOf(task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 1_500L))),
        )
    }
}
