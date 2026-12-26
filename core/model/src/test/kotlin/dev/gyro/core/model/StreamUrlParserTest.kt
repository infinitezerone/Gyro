package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamUrlParserTest {

    @Test
    fun `validates standard and extended streaming schemes`() {
        assertTrue(StreamUrlParser.isValidStreamUrl("https://example.com/live.m3u8"))
        assertTrue(StreamUrlParser.isValidStreamUrl("rtsp://192.168.1.2:554/stream1"))
        assertTrue(StreamUrlParser.isValidStreamUrl("srt://live.example.com:9000"))
        assertFalse(StreamUrlParser.isValidStreamUrl("http://"))
        assertFalse(StreamUrlParser.isValidStreamUrl("hello world"))
    }

    @Test
    fun `extracts clean url from mixed share text`() {
        val raw = "推荐你看这个直播：\"https://cdn.example.com/live/ch1.m3u8?token=abc\"（清晰度很高）"
        val parsed = StreamUrlParser.parseSmartInput(raw)
        assertNotNull(parsed)
        assertEquals("https://cdn.example.com/live/ch1.m3u8?token=abc", parsed?.url)
        assertFalse(parsed?.fromCurl ?: true)
        assertFalse(parsed?.schemeInferred ?: true)
    }

    @Test
    fun `parses multiline curl command into url and headers`() {
        val curl = """
            curl 'https://edge.example.com/video/index.m3u8' \
              -H 'Referer: https://player.example.com/' \
              --header "User-Agent: Mozilla/5.0 Test" \
              -b 'sid=xyz123'
        """.trimIndent()

        val parsed = StreamUrlParser.parseSmartInput(curl)
        assertNotNull(parsed)
        assertTrue(parsed?.fromCurl == true)
        assertEquals("https://edge.example.com/video/index.m3u8", parsed?.url)
        assertEquals("https://player.example.com/", parsed?.headers?.get("Referer"))
        assertEquals("Mozilla/5.0 Test", parsed?.headers?.get("User-Agent"))
        assertEquals("sid=xyz123", parsed?.headers?.get("Cookie"))
    }

    @Test
    fun `infers http for local ip and https for domain without scheme`() {
        val lanParsed = StreamUrlParser.parseSmartInput("192.168.1.10:8080/live.m3u8")
        assertEquals("http://192.168.1.10:8080/live.m3u8", lanParsed?.url)
        assertTrue(lanParsed?.schemeInferred == true)

        val domainParsed = StreamUrlParser.parseSmartInput("media.example.com/demo/movie.mp4")
        assertEquals("https://media.example.com/demo/movie.mp4", domainParsed?.url)
        assertTrue(domainParsed?.schemeInferred == true)
    }

    @Test
    fun `detects stream format badge and infers readable title`() {
        assertEquals("HLS · m3u8", StreamUrlParser.detectFormatBadge("https://a.com/master.m3u8?t=1")?.label)
        assertEquals("RTSP", StreamUrlParser.detectFormatBadge("rtsp://10.0.0.5/cam")?.label)
        assertEquals("MP4", StreamUrlParser.detectFormatBadge("example.com/film%20demo.mp4")?.label)

        assertEquals("film demo.mp4", StreamUrlParser.inferTitleFromUrl("https://example.com/v/film%20demo.mp4"))
        assertEquals("cdn.example.com", StreamUrlParser.inferTitleFromUrl("https://cdn.example.com/live/index.m3u8"))
        assertEquals(
            "我的视频+1 [1080p].mp4",
            StreamUrlParser.inferTitleFromUrl("https://example.com/v/我的视频+1 [1080p].mp4?sign=xyz"),
        )
        assertEquals(
            "demo movie.mkv",
            StreamUrlParser.inferTitleFromUrl("https://cdn.example.com/dl?response-content-disposition=attachment;filename=demo+movie.mkv"),
        )
        assertEquals(
            "clip.mp4",
            StreamUrlParser.inferTitleFromUrl("https://cdn.example.com/dl?attname=clip.mp4&e=123"),
        )
        assertEquals(
            "测试.mp4",
            StreamUrlParser.cleanStoredStreamTitle(
                "%E6%B5%8B%E8%AF%95.mp4?sign=abc",
                "https://example.com/%E6%B5%8B%E8%AF%95.mp4?sign=abc",
            ),
        )
        assertEquals(
            "dl.mypikpak.com",
            StreamUrlParser.inferTitleFromUrl("https://dl.mypikpak.com/download?fid=12345"),
        )
        assertEquals(
            "Interstellar",
            StreamUrlParser.inferTitleFromUrl("https://cdn.example.com/movies/Interstellar/index.m3u8"),
        )
        assertEquals(
            "dl.mypikpak.com",
            StreamUrlParser.cleanStoredStreamTitle(
                "download",
                "https://dl.mypikpak.com/download?fid=123",
            ),
        )
    }

    @Test
    fun `detects likely m3u and m3u8 playlist urls over http and https`() {
        assertTrue(StreamUrlParser.isLikelyPlaylistUrl("https://example.com/channels.m3u8"))
        assertTrue(StreamUrlParser.isLikelyPlaylistUrl("http://192.168.1.2/tv.m3u?token=abc"))
        assertTrue(StreamUrlParser.isLikelyPlaylistUrl("iptv.example.com/live.m3u8"))
        assertFalse(StreamUrlParser.isLikelyPlaylistUrl("https://example.com/movie.mp4"))
        assertFalse(StreamUrlParser.isLikelyPlaylistUrl("rtsp://10.0.0.1/live.m3u8"))
    }

    @Test
    fun `direct file download urls exclude manifests and non-http schemes`() {
        assertTrue(StreamUrlParser.isDirectFileDownloadUrl("https://example.com/movie.mp4?token=abc"))
        assertTrue(StreamUrlParser.isDirectFileDownloadUrl("http://example.com/download?id=1"))
        assertFalse(StreamUrlParser.isDirectFileDownloadUrl("https://example.com/live.m3u8"))
        assertFalse(StreamUrlParser.isDirectFileDownloadUrl("https://example.com/list.m3u"))
        assertFalse(StreamUrlParser.isDirectFileDownloadUrl("https://example.com/manifest.mpd"))
        assertFalse(StreamUrlParser.isDirectFileDownloadUrl("rtsp://example.com/live"))
        assertFalse(StreamUrlParser.isDirectFileDownloadUrl("content://media/external/video/1"))
    }

    @Test
    fun `distinguishes hls playlist urls from generic m3u and dash`() {
        assertTrue(StreamUrlParser.isHlsPlaylistUrl("https://example.com/video/index.m3u8?token=1"))
        assertTrue(StreamUrlParser.isHlsPlaylistUrl("http://192.168.1.2/vod.M3U8#t=10"))
        assertFalse(StreamUrlParser.isHlsPlaylistUrl("https://example.com/channels.m3u"))
        assertFalse(StreamUrlParser.isHlsPlaylistUrl("https://example.com/manifest.mpd"))
        assertFalse(StreamUrlParser.isHlsPlaylistUrl("rtsp://example.com/live.m3u8"))

        assertTrue(StreamUrlParser.isDownloadableHttpUrl("https://example.com/movie.mp4"))
        assertTrue(StreamUrlParser.isDownloadableHttpUrl("https://example.com/vod/index.m3u8"))
        assertFalse(StreamUrlParser.isDownloadableHttpUrl("https://example.com/channels.m3u"))
        assertFalse(StreamUrlParser.isDownloadableHttpUrl("https://example.com/manifest.mpd"))
    }

    @Test
    fun `returns null for invalid text`() {
        assertNull(StreamUrlParser.parseSmartInput("   "))
        assertNull(StreamUrlParser.parseSmartInput("not a url"))
    }

    @Test
    fun `isValidStreamUrl rejects missing host and invalid ports`() {
        assertFalse(StreamUrlParser.isValidStreamUrl("http:///"))
        assertFalse(StreamUrlParser.isValidStreamUrl("https://:8080/live"))
        assertFalse(StreamUrlParser.isValidStreamUrl("https://example.com:70000/stream.m3u8"))
        assertTrue(StreamUrlParser.isValidStreamUrl("http://192.168.1.10:8080/live.ts"))
        assertTrue(StreamUrlParser.isValidStreamUrl("http://[::1]:8080/live.m3u8"))
    }

    @Test
    fun `classifyStreamUrl distinguishes streams non-media web pages and opaque http`() {
        assertEquals(StreamUrlKind.DIRECT_STREAM, StreamUrlParser.classifyStreamUrl("https://cdn.example.com/live/master.m3u8?token=abc"))
        assertEquals(StreamUrlKind.DIRECT_STREAM, StreamUrlParser.classifyStreamUrl("rtmp://live.example.com/app/key"))
        assertEquals(StreamUrlKind.NON_MEDIA_FILE, StreamUrlParser.classifyStreamUrl("https://example.com/poster.jpg"))
        assertEquals(StreamUrlKind.NON_MEDIA_FILE, StreamUrlParser.classifyStreamUrl("https://example.com/app.apk"))
        assertEquals(StreamUrlKind.WEB_PAGE, StreamUrlParser.classifyStreamUrl("https://x.com/i/broadcasts/1RDGlA"))
        assertEquals(StreamUrlKind.WEB_PAGE, StreamUrlParser.classifyStreamUrl("https://www.bilibili.com/video/BV1xx411c7mD"))
        assertEquals(StreamUrlKind.WEB_PAGE, StreamUrlParser.classifyStreamUrl("https://baidu.com"))
        assertEquals(StreamUrlKind.WEB_PAGE, StreamUrlParser.classifyStreamUrl("https://example.com/watch.html"))
        assertEquals(StreamUrlKind.UNKNOWN_HTTP, StreamUrlParser.classifyStreamUrl("https://emby.local/Videos/123/stream?static=true"))
    }
}
