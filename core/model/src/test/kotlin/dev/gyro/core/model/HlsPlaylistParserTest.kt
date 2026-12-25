package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistParserTest {

    @Test
    fun `parses master playlist and sorts variants highest quality first`() {
        val manifest = """
            #EXTM3U
            #EXT-X-VERSION:4
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Japanese",LANGUAGE="ja",DEFAULT=YES,AUTOSELECT=YES,URI="audio/ja.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Chinese",LANGUAGE="zh",DEFAULT=NO,URI="subs/zh.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1800000,RESOLUTION=854x480,FRAME-RATE=29.97,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="aud",SUBTITLES="subs"
            480p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=6200000,AVERAGE-BANDWIDTH=5500000,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,mp4a.40.2",AUDIO="aud"
            /streams/1080p/index.m3u8?token=abc
            #EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=1280x720,FRAME-RATE=30.0
            https://other-cdn.example.com/720p/index.m3u8
        """.trimIndent()

        val parsed = HlsPlaylistParser.parse("https://cdn.example.com/video/master.m3u8?sig=1", manifest)
        assertTrue(parsed is HlsPlaylist.Master)
        val master = parsed as HlsPlaylist.Master

        assertEquals(3, master.variants.size)
        assertEquals(1080, master.variants[0].height)
        assertEquals(1920, master.variants[0].width)
        assertEquals("1080p", master.variants[0].resolutionLabel)
        assertEquals(60.0, master.variants[0].frameRate ?: 0.0, 0.001)
        assertEquals("https://cdn.example.com/streams/1080p/index.m3u8?token=abc", master.variants[0].url)
        assertEquals(5500000L, master.variants[0].effectiveBandwidth)
        assertEquals(687_500_000L, master.variants[0].estimatedBytes(1000.0))

        assertEquals(720, master.variants[1].height)
        assertEquals("https://other-cdn.example.com/720p/index.m3u8", master.variants[1].url)

        assertEquals(480, master.variants[2].height)
        assertEquals("https://cdn.example.com/video/480p/index.m3u8", master.variants[2].url)
        assertEquals("aud", master.variants[2].audioGroupId)
        assertEquals("subs", master.variants[2].subtitleGroupId)

        assertEquals(2, master.mediaTracks.size)
        assertEquals("AUDIO", master.mediaTracks[0].type)
        assertTrue(master.mediaTracks[0].isDefault)
        assertEquals("https://cdn.example.com/video/audio/ja.m3u8", master.mediaTracks[0].uri)
        assertEquals("SUBTITLES", master.mediaTracks[1].type)
        assertEquals("https://cdn.example.com/video/subs/zh.m3u8", master.mediaTracks[1].uri)
    }

    @Test
    fun `parses vod media playlist with aes-128 key inheritance and none reset`() {
        val manifest = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-KEY:METHOD=AES-128,URI="keys/enc.key",IV=0x0000000000000000000000000000000A
            #EXTINF:5.5,
            seg_0.ts
            #EXTINF:6.0,
            seg_1.ts
            #EXT-X-DISCONTINUITY
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:4.5,
            seg_2.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val parsed = HlsPlaylistParser.parse("https://cdn.example.com/vod/list.m3u8", manifest)
        val media = parsed as HlsPlaylist.Media

        assertTrue(media.isVod)
        assertFalse(media.hasFmp4)
        assertFalse(media.hasUnsupportedEncryption)
        assertNull(media.unsupportedEncryptionMethod)
        assertEquals(6.0, media.targetDurationSec, 0.001)
        assertEquals(10L, media.mediaSequence)
        assertEquals(16.0, media.totalDurationSec, 0.001)
        assertEquals(3, media.segments.size)

        assertEquals(10L, media.segments[0].sequence)
        assertEquals("https://cdn.example.com/vod/keys/enc.key", media.segments[0].key?.uri)
        assertEquals("0x0000000000000000000000000000000A", media.segments[0].key?.ivHex)
        assertTrue(media.segments[0].key?.isAes128 == true)

        assertEquals(11L, media.segments[1].sequence)
        assertEquals(media.segments[0].key, media.segments[1].key)

        assertEquals(12L, media.segments[2].sequence)
        assertTrue(media.segments[2].discontinuity)
        assertNull(media.segments[2].key)
    }

    @Test
    fun `detects live playlist when endlist is missing`() {
        val manifest = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:42
            #EXTINF:4.0,
            chunk42.ts
            #EXTINF:4.0,
            chunk43.ts
        """.trimIndent()

        val media = HlsPlaylistParser.parse("https://live.example.com/ch1.m3u8", manifest) as HlsPlaylist.Media
        assertFalse(media.isVod)
        assertEquals(2, media.segments.size)
        assertEquals(42L, media.segments[0].sequence)
    }

    @Test
    fun `parses fmp4 init map and implicit byterange offsets`() {
        val manifest = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:4
            #EXT-X-MAP:URI="init.mp4",BYTERANGE="720@0"
            #EXTINF:4.0,
            #EXT-X-BYTERANGE:1000@720
            main.mp4
            #EXTINF:4.0,
            #EXT-X-BYTERANGE:1500
            main.mp4
            #EXT-X-ENDLIST
        """.trimIndent()

        val media = HlsPlaylistParser.parse("https://cdn.example.com/fmp4/index.m3u8", manifest) as HlsPlaylist.Media
        assertTrue(media.isVod)
        assertTrue(media.hasFmp4)
        assertEquals(2, media.segments.size)

        val map = media.segments[0].map
        assertNotNull(map)
        assertEquals("https://cdn.example.com/fmp4/init.mp4", map?.uri)
        assertEquals(HlsByteRange(length = 720L, offset = 0L), map?.byteRange)

        assertEquals(HlsByteRange(length = 1000L, offset = 720L), media.segments[0].byteRange)
        assertEquals("bytes=720-1719", media.segments[0].byteRange?.rangeHeaderValue)
        assertEquals(HlsByteRange(length = 1500L, offset = 1720L), media.segments[1].byteRange)
    }

    @Test
    fun `flags sample-aes and non-identity drm key formats as unsupported`() {
        val sampleAes = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://fairplay"
            #EXTINF:5.0,
            seg0.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val parsedSampleAes = HlsPlaylistParser.parse("https://cdn.example.com/a.m3u8", sampleAes) as HlsPlaylist.Media
        assertTrue(parsedSampleAes.hasUnsupportedEncryption)
        assertEquals("SAMPLE-AES", parsedSampleAes.unsupportedEncryptionMethod)

        val widevine = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-KEY:METHOD=AES-128,KEYFORMAT="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed",URI="license"
            #EXTINF:5.0,
            seg0.m4s
            #EXT-X-ENDLIST
        """.trimIndent()
        val parsedWidevine = HlsPlaylistParser.parse("https://cdn.example.com/b.m3u8", widevine) as HlsPlaylist.Media
        assertTrue(parsedWidevine.hasUnsupportedEncryption)
        assertTrue(parsedWidevine.hasFmp4)
        assertEquals("urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", parsedWidevine.unsupportedEncryptionMethod)
    }

    @Test
    fun `handles bom prefix and protocol-relative urls`() {
        val manifest = "\uFEFF#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:3.0,\n//edge.example.com/seg.ts?a=1\n#EXT-X-ENDLIST"
        assertTrue(HlsPlaylistParser.isHlsManifest(manifest))
        val media = HlsPlaylistParser.parse("https://origin.example.com/v/list.m3u8", manifest) as HlsPlaylist.Media
        assertEquals("https://edge.example.com/seg.ts?a=1", media.segments[0].uri)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-m3u8 content`() {
        HlsPlaylistParser.parse("https://example.com/file.m3u8", "<html>not a playlist</html>")
    }

    @Test
    fun `deduplicates identical master variants and maps video codec labels`() {
        val manifest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,mp4a.40.2"
            cdn1/1080p_avc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,mp4a.40.2"
            cdn2/1080p_avc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="hvc1.1.6.L123,mp4a.40.2"
            cdn1/1080p_hevc.m3u8
        """.trimIndent()

        val master = HlsPlaylistParser.parse("https://cdn.example.com/master.m3u8", manifest) as HlsPlaylist.Master
        assertEquals(2, master.variants.size)
        assertEquals("H.264", master.variants[0].videoCodecLabel)
        assertEquals("https://cdn.example.com/cdn1/1080p_avc.m3u8", master.variants[0].url)
        assertEquals("HEVC", master.variants[1].videoCodecLabel)
    }

    @Test
    fun `deduplicates master variants pointing to same video url across audio groups`() {
        val manifest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=7968416,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,mp4a.40.2",AUDIO="aud1"
            v9/prog_index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=8190919,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,ac-3",AUDIO="aud2"
            v9/prog_index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=6170000,RESOLUTION=1920x1080,FRAME-RATE=60.0,CODECS="avc1.64002a,mp4a.40.2",AUDIO="aud1"
            v8/prog_index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3168702,RESOLUTION=1280x720,FRAME-RATE=60.0,CODECS="avc1.640020,mp4a.40.2",AUDIO="aud1"
            v6/prog_index.m3u8
        """.trimIndent()

        val master = HlsPlaylistParser.parse("https://cdn.example.com/master.m3u8", manifest) as HlsPlaylist.Master
        assertEquals(3, master.variants.size)
        assertEquals(
            listOf(
                "https://cdn.example.com/v9/prog_index.m3u8",
                "https://cdn.example.com/v8/prog_index.m3u8",
                "https://cdn.example.com/v6/prog_index.m3u8",
            ),
            master.variants.map { it.url },
        )
        assertEquals("aud1", master.variants[0].audioGroupId)
    }
}
