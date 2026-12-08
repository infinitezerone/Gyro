package dev.gyro.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaTextFormattersTest {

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
}
