package dev.gyro.player.service

import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.OnDeviceModelInstallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNotificationTrackerTest {

    private var fakeNanoTime = 1_000_000_000L

    private fun task(
        id: String,
        status: DownloadStatus,
        downloadedBytes: Long,
        totalBytes: Long = 10_000L,
        errorMessage: String? = null,
    ) = DownloadTask(
        id = id,
        sourceId = "src",
        sourceKind = DownloadSourceKind.WEBDAV,
        path = "/$id.mp4",
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = status,
        localPath = null,
        errorMessage = errorMessage,
        createdAtMs = 0L,
        updatedAtMs = 0L,
        completedAtMs = if (status == DownloadStatus.COMPLETED) 1L else null,
    )

    @Test
    fun suppressesHistoricalResultsAndEmitsNewTransitions() {
        val tracker = DownloadNotificationTracker { fakeNanoTime }

        val initial = tracker.onTasksUpdated(
            listOf(
                task("old-done", DownloadStatus.COMPLETED, downloadedBytes = 10_000L),
                task("old-fail", DownloadStatus.FAILED, downloadedBytes = 500L, errorMessage = "404"),
                task("active-1", DownloadStatus.DOWNLOADING, downloadedBytes = 1_000L),
                task("active-2", DownloadStatus.QUEUED, downloadedBytes = 0L),
            ),
        )
        assertFalse(initial.hasNewCompleted)
        assertFalse(initial.hasNewFailed)

        val step1 = tracker.onTasksUpdated(
            listOf(
                task("old-done", DownloadStatus.COMPLETED, downloadedBytes = 10_000L),
                task("old-fail", DownloadStatus.FAILED, downloadedBytes = 500L, errorMessage = "404"),
                task("active-1", DownloadStatus.COMPLETED, downloadedBytes = 10_000L),
                task("active-2", DownloadStatus.DOWNLOADING, downloadedBytes = 200L),
            ),
        )
        assertTrue(step1.hasNewCompleted)
        assertEquals(1, step1.completedCount)
        assertEquals("active-1.mp4", step1.lastCompletedName)
        assertFalse(step1.hasNewFailed)

        val step2 = tracker.onTasksUpdated(
            listOf(
                task("active-1", DownloadStatus.COMPLETED, downloadedBytes = 10_000L),
                task("active-2", DownloadStatus.FAILED, downloadedBytes = 200L, errorMessage = "Timeout"),
            ),
        )
        assertFalse(step2.hasNewCompleted)
        assertTrue(step2.hasNewFailed)
        assertEquals(1, step2.failedCount)
        assertEquals("active-2.mp4", step2.lastFailedName)
        assertEquals("Timeout", step2.lastFailedError)
    }

    @Test
    fun aggregatesMultiTaskProgressSpeedAndEta() {
        val tracker = DownloadNotificationTracker { fakeNanoTime }
        val t0 = listOf(
            task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 0L, totalBytes = 10_000L),
            task("b", DownloadStatus.DOWNLOADING, downloadedBytes = 2_000L, totalBytes = 10_000L),
            task("c", DownloadStatus.QUEUED, downloadedBytes = 0L, totalBytes = 5_000L),
        )
        val s0 = tracker.summarizeActive(t0)
        assertEquals(2, s0.downloadingCount)
        assertEquals(1, s0.queuedCount)
        assertEquals(10, s0.progressPercent)
        assertEquals(0L, s0.bytesPerSecond)

        fakeNanoTime += 1_000_000_000L
        val t1 = listOf(
            task("a", DownloadStatus.DOWNLOADING, downloadedBytes = 2_000L, totalBytes = 10_000L),
            task("b", DownloadStatus.DOWNLOADING, downloadedBytes = 4_000L, totalBytes = 10_000L),
            task("c", DownloadStatus.QUEUED, downloadedBytes = 0L, totalBytes = 5_000L),
        )
        val s1 = tracker.summarizeActive(t1)
        assertEquals(30, s1.progressPercent)
        assertEquals(4_000L, s1.bytesPerSecond)
        assertEquals(3L, s1.etaSeconds)
    }

    @Test
    fun tracksModelTransitionsAndCombinesWithVideoProgress() {
        val tracker = DownloadNotificationTracker { fakeNanoTime }
        val modelDownloading = ModelDownloadNotificationItem(
            key = "asr:PARAKEET_TDT_JA_INT8",
            title = "Parakeet TDT-CTC 0.6B 日语 (INT8)",
            kind = MODEL_KIND_ASR,
            idName = "PARAKEET_TDT_JA_INT8",
            state = OnDeviceModelInstallState.Downloading(
                progress = 0.5f,
                downloadedBytes = 5_000L,
                totalBytes = 10_000L,
                bytesPerSecond = 2_000L,
            ),
        )
        val seed = tracker.onModelsUpdated(listOf(modelDownloading))
        assertFalse(seed.hasNewCompleted)
        assertFalse(seed.hasNewFailed)

        val combined = tracker.summarizeActive(
            tasks = listOf(task("v1", DownloadStatus.DOWNLOADING, downloadedBytes = 5_000L, totalBytes = 10_000L)),
            models = listOf(modelDownloading),
        )
        assertEquals(2, combined.totalInFlightCount)
        assertEquals(50, combined.progressPercent)
        assertEquals(2_000L, combined.bytesPerSecond)
        assertEquals(5L, combined.etaSeconds)

        val installed = tracker.onModelsUpdated(
            listOf(modelDownloading.copy(state = OnDeviceModelInstallState.Installed(10_000L))),
        )
        assertTrue(installed.hasNewCompleted)
        assertEquals(1, installed.completedCount)
        assertEquals("Parakeet TDT-CTC 0.6B 日语 (INT8)", installed.lastCompletedName)
        assertFalse(installed.hasNewFailed)
    }
}
