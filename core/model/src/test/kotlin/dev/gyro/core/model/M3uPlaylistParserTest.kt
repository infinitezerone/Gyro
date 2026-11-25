package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uPlaylistParserTest {

    @Test
    fun parsesExtendedM3uWithExtInfAttributesHeadersAndRelativeUrls() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-name="CCTV-1" group-title="央视",CCTV-1 综合 4K
            #EXTVLCOPT:http-user-agent=MyAgent/1.0
            #EXTVLCOPT:http-referrer=https://live.example.com/
            https://cdn.example.com/cctv1.m3u8

            #EXTINF:120,Relative Episode
            videos/ep02.mp4

            #EXTINF:-1,
            https://dl.example.com/download/?filename=Special.mkv
        """.trimIndent()

        val parsed = M3uPlaylistParser.parse(m3u, baseUrl = "https://host.example.com/lists/tv.m3u")

        assertFalse(parsed.isHlsMediaPlaylist)
        assertEquals(3, parsed.entries.size)

        assertEquals("CCTV-1 综合 4K", parsed.entries[0].title)
        assertEquals("央视", parsed.entries[0].groupTitle)
        assertEquals("https://cdn.example.com/cctv1.m3u8", parsed.entries[0].url)
        assertEquals(
            mapOf("User-Agent" to "MyAgent/1.0", "Referer" to "https://live.example.com/"),
            parsed.entries[0].httpHeaders,
        )

        assertEquals("Relative Episode", parsed.entries[1].title)
        assertEquals("https://host.example.com/lists/videos/ep02.mp4", parsed.entries[1].url)
        assertTrue(parsed.entries[1].httpHeaders.isEmpty())

        assertEquals("Special.mkv", parsed.entries[2].title)
        assertEquals("https://dl.example.com/download/?filename=Special.mkv", parsed.entries[2].url)
    }

    @Test
    fun detectsHlsMediaPlaylistWithoutSplittingIntoChunks() {
        val hls = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.000,
            seg001.ts
            #EXTINF:6.000,
            seg002.ts
        """.trimIndent()

        val parsed = M3uPlaylistParser.parse(hls, baseUrl = "https://live.example.com/index.m3u8")

        assertTrue(parsed.isHlsMediaPlaylist)
        assertTrue(parsed.entries.isEmpty())
    }
}
