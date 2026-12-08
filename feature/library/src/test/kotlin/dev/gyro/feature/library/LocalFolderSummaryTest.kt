package dev.gyro.feature.library

import dev.gyro.core.model.VideoMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFolderSummaryTest {

    @Test
    fun buildLocalFolderSummaries_groupsCountsSumsAndSortsAlphabetically() {
        assertTrue(buildLocalFolderSummaries(emptyList()).isEmpty())

        val videos = listOf(
            sampleVideo(id = 1L, folderName = "Movies", sizeBytes = 1024L * 1024L * 500L, dateModified = 100L),
            sampleVideo(id = 2L, folderName = "anime", sizeBytes = 1024L * 1024L * 200L, dateModified = 300L),
            sampleVideo(id = 3L, folderName = "Movies", sizeBytes = -10L, dateModified = 250L),
            sampleVideo(id = 4L, folderName = "Camera", sizeBytes = 1024L * 1024L * 50L, dateModified = 150L),
        )

        val summaries = buildLocalFolderSummaries(videos)
        assertEquals(listOf("anime", "Camera", "Movies"), summaries.map { it.folderName })

        val anime = summaries[0]
        assertEquals(1, anime.videoCount)
        assertEquals(1024L * 1024L * 200L, anime.totalSizeBytes)
        assertEquals(300L, anime.latestModified)

        val movies = summaries[2]
        assertEquals(2, movies.videoCount)
        assertEquals(1024L * 1024L * 500L, movies.totalSizeBytes)
        assertEquals(250L, movies.latestModified)
    }

    @Test
    fun buildLocalFolderSummaries_sortsByAllFolderSortOrders() {
        val videos = listOf(
            // Movies: count=2, totalSize=300, latest=100
            sampleVideo(id = 1L, folderName = "Movies", sizeBytes = 100L, dateModified = 80L),
            sampleVideo(id = 2L, folderName = "Movies", sizeBytes = 200L, dateModified = 100L),
            // Anime: count=1, totalSize=500, latest=400
            sampleVideo(id = 3L, folderName = "Anime", sizeBytes = 500L, dateModified = 400L),
            // Beta: count=2, totalSize=300, latest=250 (ties Movies on count and size, tests secondary A-Z order)
            sampleVideo(id = 4L, folderName = "Beta", sizeBytes = 150L, dateModified = 200L),
            sampleVideo(id = 5L, folderName = "Beta", sizeBytes = 150L, dateModified = 250L),
        )

        assertEquals(
            listOf("Anime", "Beta", "Movies"),
            buildLocalFolderSummaries(videos, FolderSortOrder.NAME_ASC).map { it.folderName },
        )
        assertEquals(
            listOf("Movies", "Beta", "Anime"),
            buildLocalFolderSummaries(videos, FolderSortOrder.NAME_DESC).map { it.folderName },
        )
        assertEquals(
            listOf("Anime", "Beta", "Movies"),
            buildLocalFolderSummaries(videos, FolderSortOrder.LATEST_MODIFIED_DESC).map { it.folderName },
        )
        assertEquals(
            listOf("Beta", "Movies", "Anime"),
            buildLocalFolderSummaries(videos, FolderSortOrder.VIDEO_COUNT_DESC).map { it.folderName },
        )
        assertEquals(
            listOf("Anime", "Beta", "Movies"),
            buildLocalFolderSummaries(videos, FolderSortOrder.TOTAL_SIZE_DESC).map { it.folderName },
        )
    }

    @Test
    fun formatTotalSize_formatsUnitsConsistentWithVideoMediaItem() {
        assertEquals("--", formatTotalSize(0L))
        assertEquals("--", formatTotalSize(-100L))
        assertEquals("512 KB", formatTotalSize(512L * 1024L))
        assertEquals("256.0 MB", formatTotalSize(256L * 1024L * 1024L))
        assertEquals("2.5 GB", formatTotalSize((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    private fun sampleVideo(
        id: Long,
        folderName: String,
        sizeBytes: Long,
        dateModified: Long,
    ): VideoMediaItem = VideoMediaItem(
        id = id,
        uriString = "content://media/external/video/media/$id",
        displayName = "video_$id.mp4",
        durationMs = 60_000L,
        sizeBytes = sizeBytes,
        width = 1920,
        height = 1080,
        dateModified = dateModified,
        folderName = folderName,
    )
}
