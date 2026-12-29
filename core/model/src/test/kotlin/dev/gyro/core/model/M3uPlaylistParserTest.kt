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

    @Test
    fun parsesPlsPlaylistInNumericOrderWithTitlesAndRelativePaths() {
        val pls = "\uFEFF" + """
            [playlist]
            ; comment line
            NumberOfEntries=3
            File10=https://cdn.example.com/ch10.m3u8
            Title10=Channel 10
            file2=streams/ep02.mp4
            title2=Episode Two
            File1=https://cdn.example.com/ch1.mp4
            Version=2
        """.trimIndent()

        val parsed = M3uPlaylistParser.parse(pls, baseUrl = "https://host.example.com/lists/tv.pls")

        assertFalse(parsed.isHlsMediaPlaylist)
        assertEquals(3, parsed.entries.size)

        assertEquals("https://cdn.example.com/ch1.mp4", parsed.entries[0].url)
        assertEquals("ch1.mp4", parsed.entries[0].title)

        assertEquals("https://host.example.com/lists/streams/ep02.mp4", parsed.entries[1].url)
        assertEquals("Episode Two", parsed.entries[1].title)

        assertEquals("https://cdn.example.com/ch10.m3u8", parsed.entries[2].url)
        assertEquals("Channel 10", parsed.entries[2].title)

        val localPls = """
            [playlist]
            File1=/storage/emulated/0/Movies/local.mkv
            Title1=Local MKV
        """.trimIndent()
        val localParsed = M3uPlaylistParser.parse(localPls)
        assertEquals(1, localParsed.entries.size)
        assertEquals("file:///storage/emulated/0/Movies/local.mkv", localParsed.entries[0].url)
        assertEquals("Local MKV", localParsed.entries[0].title)
    }

    @Test
    fun supportsM3uM3u8AndPlsFilenamesAndFormatLabels() {
        assertTrue(isSupportedPlaylistFilename("channels.m3u"))
        assertTrue(isSupportedPlaylistFilename("live.M3U8"))
        assertTrue(isSupportedPlaylistFilename("radio.PLS"))
        assertFalse(isSupportedPlaylistFilename("notes.txt"))

        val plsFile = LocalM3uFile(
            uriString = "content://media/external/file/1",
            displayName = "radio.pls",
            folderName = "Download",
            sizeBytes = 128L,
            dateModified = 100L,
        )
        assertEquals("PLS", plsFile.formatLabel)
        assertEquals("radio", plsFile.title)
    }
}
