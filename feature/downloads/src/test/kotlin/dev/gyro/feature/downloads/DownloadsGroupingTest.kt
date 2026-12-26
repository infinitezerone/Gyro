package dev.gyro.feature.downloads

import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsGroupingTest {

    @Test
    fun `tasks in same collection with at least two items collapse into folder`() {
        val t1 = sampleTask(id = "1", path = "https://cdn.example.com/a.mp4", completedAtMs = 100L)
        val t2 = sampleTask(id = "2", path = "https://cdn.example.com/b.mp4", completedAtMs = 200L)
        val t3 = sampleTask(id = "3", path = "https://cdn.example.com/c.mp4", completedAtMs = 300L)
        val collectionMap = mapOf(
            t1.remoteUri to ("col1" to "Anime S1"),
            t2.remoteUri to ("col1" to "Anime S1"),
            t3.remoteUri to ("col2" to "Solo Movie"),
        )

        val entries = buildCompletedDownloadEntries(
            completedTasks = listOf(t1, t2, t3),
            collectionFolderByUri = collectionMap,
            sortField = DownloadsSortField.TIME,
            sortAscending = false,
        )

        assertEquals(2, entries.size)
        val first = entries[0] as CompletedDownloadEntry.Single
        assertEquals("3", first.task.id)
        val folder = entries[1] as CompletedDownloadEntry.Folder
        assertEquals("collection:col1", folder.key)
        assertEquals("Anime S1", folder.title)
        assertEquals(listOf("2", "1"), folder.tasks.map { it.id })
        assertEquals(200L, folder.latestCompletedAtMs)
    }

    @Test
    fun `remote tasks group by sourceId and parent directory`() {
        val s1a = sampleTask(
            id = "a",
            sourceId = "nas1",
            sourceKind = DownloadSourceKind.SMB,
            path = "/Anime/ShowA/ep01.mkv",
            totalBytes = 1_000L,
        )
        val s1b = sampleTask(
            id = "b",
            sourceId = "nas1",
            sourceKind = DownloadSourceKind.SMB,
            path = "/Anime/ShowA/ep02.mkv",
            totalBytes = 2_000L,
        )
        val s2a = sampleTask(
            id = "c",
            sourceId = "nas2",
            sourceKind = DownloadSourceKind.SMB,
            path = "/Anime/ShowA/ep03.mkv",
            totalBytes = 3_000L,
        )

        val entries = buildCompletedDownloadEntries(
            completedTasks = listOf(s1a, s1b, s2a),
            collectionFolderByUri = emptyMap(),
            sortField = DownloadsSortField.SIZE,
            sortAscending = false,
        )

        assertEquals(2, entries.size)
        assertTrue(entries[0] is CompletedDownloadEntry.Folder)
        val folder = entries[0] as CompletedDownloadEntry.Folder
        assertEquals("ShowA", folder.title)
        assertEquals(3_000L, folder.totalBytes)
        assertEquals(listOf("a", "b"), folder.tasks.map { it.id }.sorted())
        assertTrue(entries[1] is CompletedDownloadEntry.Single)
        assertEquals("c", (entries[1] as CompletedDownloadEntry.Single).task.id)
    }

    @Test
    fun `ungrouped http urls stay single and sort by name ascending`() {
        val t1 = sampleTask(id = "1", path = "https://example.com/zeta.mp4", displayName = "Zeta")
        val t2 = sampleTask(id = "2", path = "https://example.com/alpha.mp4", displayName = "Alpha")

        val entries = buildCompletedDownloadEntries(
            completedTasks = listOf(t1, t2),
            collectionFolderByUri = emptyMap(),
            sortField = DownloadsSortField.NAME,
            sortAscending = true,
        )

        assertEquals(
            listOf("2", "1"),
            entries.map { (it as CompletedDownloadEntry.Single).task.id },
        )
    }

    private fun sampleTask(
        id: String,
        sourceId: String = "",
        sourceKind: DownloadSourceKind = DownloadSourceKind.HTTP_URL,
        path: String,
        totalBytes: Long = 500L,
        completedAtMs: Long = 100L,
        displayName: String? = null,
    ): DownloadTask = DownloadTask(
        id = id,
        sourceId = sourceId,
        sourceKind = sourceKind,
        path = path,
        totalBytes = totalBytes,
        downloadedBytes = totalBytes,
        status = DownloadStatus.COMPLETED,
        localPath = "/data/user/0/dev.gyro.player/files/downloads/$id.mp4",
        errorMessage = null,
        createdAtMs = completedAtMs,
        updatedAtMs = completedAtMs,
        completedAtMs = completedAtMs,
        displayName = displayName,
    )
}
