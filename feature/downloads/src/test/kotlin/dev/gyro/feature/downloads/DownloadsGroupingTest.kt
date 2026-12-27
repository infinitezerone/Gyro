package dev.gyro.feature.downloads

import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsGroupingTest {

    @Test
    fun `tasks in same collection always stay in folder including single item`() {
        val t1 = sampleTask(id = "1", path = "https://cdn.example.com/a.mp4", completedAtMs = 100L)
        val t2 = sampleTask(id = "2", path = "https://cdn.example.com/b.mp4", completedAtMs = 200L)
        val t3 = sampleTask(id = "3", path = "https://cdn.example.com/c.mp4", completedAtMs = 300L)
        val collectionMap = mapOf(
            t1.remoteUri to ("col1" to "Anime S1"),
            t2.remoteUri to ("col1" to "Anime S1"),
            t3.remoteUri to ("col2" to "Solo Movie"),
        )

        val entries = buildDownloadEntries(
            tasks = listOf(t1, t2, t3),
            collectionFolderByUri = collectionMap,
            sortField = DownloadsSortField.TIME,
            sortAscending = false,
        )

        assertEquals(2, entries.size)
        val soloFolder = entries[0] as DownloadEntry.Folder
        assertEquals("collection:col2", soloFolder.key)
        assertEquals("Solo Movie", soloFolder.title)
        assertEquals(listOf("3"), soloFolder.tasks.map { it.id })
        assertEquals(1, soloFolder.completedCount)
        assertEquals(0, soloFolder.activeCount)

        val animeFolder = entries[1] as DownloadEntry.Folder
        assertEquals("collection:col1", animeFolder.key)
        assertEquals("Anime S1", animeFolder.title)
        assertEquals(listOf("2", "1"), animeFolder.tasks.map { it.id })
        assertEquals(200L, animeFolder.latestActivityAtMs)
    }

    @Test
    fun `remote tasks group active and completed together by sourceId and parent directory`() {
        val s1Done = sampleTask(
            id = "a",
            sourceId = "nas1",
            sourceKind = DownloadSourceKind.SMB,
            path = "/Anime/ShowA/ep01.mkv",
            totalBytes = 1_000L,
            status = DownloadStatus.COMPLETED,
        )
        val s1Active = sampleTask(
            id = "b",
            sourceId = "nas1",
            sourceKind = DownloadSourceKind.SMB,
            path = "/Anime/ShowA/ep02.mkv",
            totalBytes = 2_000L,
            downloadedBytes = 500L,
            status = DownloadStatus.DOWNLOADING,
        )
        val s2Single = sampleTask(
            id = "c",
            sourceId = "nas2",
            sourceKind = DownloadSourceKind.SMB,
            path = "/Anime/ShowA/ep03.mkv",
            totalBytes = 4_000L,
            downloadedBytes = 0L,
            status = DownloadStatus.QUEUED,
        )

        val entries = buildDownloadEntries(
            tasks = listOf(s1Done, s1Active, s2Single),
            collectionFolderByUri = emptyMap(),
            sortField = DownloadsSortField.SIZE,
            sortAscending = false,
        )

        assertEquals(2, entries.size)
        val nas2Folder = entries[0] as DownloadEntry.Folder
        assertEquals("remote:nas2:/Anime/ShowA", nas2Folder.key)
        assertEquals(0, nas2Folder.completedCount)
        assertEquals(1, nas2Folder.activeCount)
        assertTrue(nas2Folder.hasRunningTasks)

        val nas1Folder = entries[1] as DownloadEntry.Folder
        assertEquals("ShowA", nas1Folder.title)
        assertEquals(3_000L, nas1Folder.totalBytes)
        assertEquals(1_500L, nas1Folder.downloadedBytes)
        assertEquals(0.5f, nas1Folder.progressFraction!!, 0.001f)
        assertEquals(1, nas1Folder.completedCount)
        assertEquals(1, nas1Folder.activeCount)
        assertTrue(nas1Folder.hasRunningTasks)
        assertFalse(nas1Folder.hasFailedTasks)
    }

    @Test
    fun `ungrouped http urls stay single and sort by name ascending`() {
        val t1 = sampleTask(id = "1", path = "https://example.com/zeta.mp4", displayName = "Zeta")
        val t2 = sampleTask(id = "2", path = "https://example.com/alpha.mp4", displayName = "Alpha")

        val entries = buildDownloadEntries(
            tasks = listOf(t1, t2),
            collectionFolderByUri = emptyMap(),
            sortField = DownloadsSortField.NAME,
            sortAscending = true,
        )

        assertEquals(
            listOf("2", "1"),
            entries.map { (it as DownloadEntry.Single).task.id },
        )
    }

    @Test
    fun `summarizeActiveQueue aggregates speed eta and counts`() {
        assertNull(summarizeActiveQueue(emptyList(), emptyMap(), waitingForWifi = false))

        val t1 = sampleTask(
            id = "1",
            path = "https://example.com/a.mp4",
            totalBytes = 10_000L,
            downloadedBytes = 4_000L,
            status = DownloadStatus.DOWNLOADING,
        )
        val t2 = sampleTask(
            id = "2",
            path = "https://example.com/b.mp4",
            totalBytes = 10_000L,
            downloadedBytes = 1_000L,
            status = DownloadStatus.PAUSED,
        )
        val summary = summarizeActiveQueue(
            activeTasks = listOf(t1, t2),
            speeds = mapOf("1" to DownloadSpeed(bytesPerSecond = 1_000L, etaSeconds = 6L)),
            waitingForWifi = false,
        )

        assertNotNull(summary)
        assertEquals(2, summary!!.totalCount)
        assertEquals(1, summary.downloadingCount)
        assertEquals(1, summary.pausedCount)
        assertEquals(5_000L, summary.downloadedBytes)
        assertEquals(20_000L, summary.totalBytes)
        assertEquals(0.25f, summary.progressFraction!!, 0.001f)
        assertEquals(1_000L, summary.bytesPerSecond)
        assertEquals(15L, summary.etaSeconds)
    }

    private fun sampleTask(
        id: String,
        sourceId: String = "",
        sourceKind: DownloadSourceKind = DownloadSourceKind.HTTP_URL,
        path: String,
        totalBytes: Long = 500L,
        downloadedBytes: Long = totalBytes,
        status: DownloadStatus = DownloadStatus.COMPLETED,
        completedAtMs: Long = 100L,
        displayName: String? = null,
    ): DownloadTask = DownloadTask(
        id = id,
        sourceId = sourceId,
        sourceKind = sourceKind,
        path = path,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = status,
        localPath = if (status == DownloadStatus.COMPLETED) {
            "/data/user/0/dev.gyro.player/files/downloads/$id.mp4"
        } else {
            null
        },
        errorMessage = null,
        createdAtMs = completedAtMs,
        updatedAtMs = completedAtMs,
        completedAtMs = if (status == DownloadStatus.COMPLETED) completedAtMs else null,
        displayName = displayName,
    )
}
