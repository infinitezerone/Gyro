package dev.gyro.feature.home.component

import dev.gyro.core.model.VideoMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaItemCardTest {

    @Test
    fun parseLocalTitleAndFormat_stripsKnownVideoExtensions() {
        assertEquals("movie" to "MP4", parseLocalTitleAndFormat("movie.mp4"))
        assertEquals("demo" to "MKV", parseLocalTitleAndFormat("demo.mkv"))
        assertEquals("clip" to "WEBM", parseLocalTitleAndFormat("clip.webm"))
        assertEquals("stream" to "M3U8", parseLocalTitleAndFormat("stream.m3u8"))
    }

    @Test
    fun parseLocalTitleAndFormat_handlesUppercaseAndMultiDotFilenames() {
        assertEquals("CLIP" to "MP4", parseLocalTitleAndFormat("CLIP.MP4"))
        assertEquals(
            "S01.E02.1080p.HDR.x265" to "MKV",
            parseLocalTitleAndFormat("S01.E02.1080p.HDR.x265.mkv"),
        )
    }

    @Test
    fun parseLocalTitleAndFormat_preservesEdgeFilenamesWithoutKnownExtension() {
        assertEquals("MyVideo" to null, parseLocalTitleAndFormat("MyVideo"))
        assertEquals(".mp4" to null, parseLocalTitleAndFormat(".mp4"))
        assertEquals("video." to null, parseLocalTitleAndFormat("video."))
        assertEquals("archive.tar.gz" to null, parseLocalTitleAndFormat("archive.tar.gz"))
        assertEquals("video.part" to null, parseLocalTitleAndFormat("video.part"))
        assertEquals("" to null, parseLocalTitleAndFormat(""))
    }

    @Test
    fun parseStreamProtocolBadge_detectsProtocolsAndStreamFormats() {
        assertEquals(
            "HLS",
            parseStreamProtocolBadge("https://cdn.example.com/live/ch1.m3u8?token=abc#t=10"),
        )
        assertEquals(
            "DASH",
            parseStreamProtocolBadge("https://cdn.example.com/manifest.mpd?id=1"),
        )
        assertEquals("RTSP", parseStreamProtocolBadge("rtsp://192.168.1.100:554/live"))
        assertEquals("RTSP", parseStreamProtocolBadge("RTSP://camera.local/stream"))
        assertEquals("RTMP", parseStreamProtocolBadge("rtmp://live.stream.net/app/key"))
        assertEquals("HTTPS", parseStreamProtocolBadge("https://media.example.com/movie"))
        assertEquals("HTTP", parseStreamProtocolBadge("http://192.168.1.10:8080/video"))
    }

    @Test
    fun parseStreamProtocolBadge_fallsBackToStreamForUnknownOrEmpty() {
        assertEquals("STREAM", parseStreamProtocolBadge("ftp://files.local/movie.mkv"))
        assertEquals("STREAM", parseStreamProtocolBadge("mms://stream.local/ch1"))
        assertEquals("STREAM", parseStreamProtocolBadge("example.com/no-scheme"))
        assertEquals("STREAM", parseStreamProtocolBadge(""))
    }

    @Test
    fun formatStreamSubtitle_stripsSchemeAndTrailingSlashSafely() {
        assertEquals(
            "192.168.1.2:1935/live",
            formatStreamSubtitle("rtmp://192.168.1.2:1935/live/"),
        )
        assertEquals(
            "cdn.example.com/ch1.m3u8?token=abc",
            formatStreamSubtitle("https://cdn.example.com/ch1.m3u8?token=abc"),
        )
        assertEquals("no-scheme/path", formatStreamSubtitle("no-scheme/path/"))
        assertEquals("", formatStreamSubtitle(""))
    }

    @Test
    fun buildNetworkStreamRowText_avoidsDuplicateUrlForUntitledStreams() {
        assertEquals(
            "CCTV-1 4K Live" to "HLS · live.stream.net/hls/live.m3u8",
            buildNetworkStreamRowText(
                title = "  CCTV-1 4K Live  ",
                uriString = "https://live.stream.net/hls/live.m3u8/",
                protocol = "HLS",
                durationLabel = "LIVE",
            ),
        )
        assertEquals(
            "192.168.1.100:554/live" to "RTSP · LIVE",
            buildNetworkStreamRowText(
                title = "",
                uriString = "rtsp://192.168.1.100:554/live",
                protocol = "RTSP",
                durationLabel = "LIVE",
            ),
        )
        assertEquals(
            "cdn.example.com/vod/ep01.mp4" to "HTTPS · 24:10",
            buildNetworkStreamRowText(
                title = "   ",
                uriString = "https://cdn.example.com/vod/ep01.mp4",
                protocol = "HTTPS",
                durationLabel = "24:10",
            ),
        )
    }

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
