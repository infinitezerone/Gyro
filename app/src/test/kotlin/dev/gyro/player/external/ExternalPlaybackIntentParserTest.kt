package dev.gyro.player.external

import android.content.Intent
import android.net.TestUri
import dev.gyro.core.testing.rules.MockUriRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ExternalPlaybackIntentParserTest {

    @get:Rule
    val mockUriRule = MockUriRule()

    @Test
    fun parseViewIntentWithMxPlayerExtras() {
        val videoUri = TestUri("https://stream.example.com/ep01.mkv")
        val subEn = TestUri("https://stream.example.com/ep01.en.srt")
        val subZh = TestUri("https://stream.example.com/ep01.zh.ass")

        val request = ExternalPlaybackIntentParser.parseRaw(
            action = Intent.ACTION_VIEW,
            dataUri = videoUri,
            title = "Episode 01",
            positionMs = 123_456L,
            headersArray = arrayOf(
                "User-Agent", "MyApp/2.0",
                "Referer", "https://stream.example.com/",
                "Cookie", "token=xyz",
                "dangling-key",
            ),
            subUris = listOf(subEn, subZh),
            subNames = listOf("English", "中文"),
            enabledSubUris = listOf(subZh),
            returnResult = true,
        )

        assertNotNull(request)
        request!!
        assertEquals(videoUri, request.primaryUri)
        assertEquals("Episode 01", request.title)
        assertEquals(123_456L, request.startPositionMs)
        assertEquals(
            mapOf(
                "User-Agent" to "MyApp/2.0",
                "Referer" to "https://stream.example.com/",
                "Cookie" to "token=xyz",
            ),
            request.httpHeaders,
        )
        assertEquals(2, request.subtitles.size)
        assertEquals("English", request.subtitles[0].title)
        assertFalse(request.subtitles[0].select)
        assertEquals("中文", request.subtitles[1].title)
        assertTrue(request.subtitles[1].select)
        assertTrue(request.returnResult)
        assertTrue(request.playlist.isEmpty())
    }

    @Test
    fun parseVideoListBuildsOrderedPlaylistTargetingPrimaryUri() {
        val ep1 = TestUri("https://cdn.example.com/1.mp4")
        val ep2 = TestUri("https://cdn.example.com/2.mp4")
        val ep3 = TestUri("https://cdn.example.com/3.mp4")

        val request = ExternalPlaybackIntentParser.parseRaw(
            action = Intent.ACTION_VIEW,
            dataUri = ep2,
            videoListUris = listOf(ep1, ep2, ep3),
            videoListNames = listOf("EP 1", "EP 2", "EP 3"),
        )!!

        assertEquals(ep2, request.primaryUri)
        assertEquals(3, request.playlist.size)
        assertEquals(1, request.targetItemIndex)
        assertEquals("EP 1", request.playlist[0].displayName)
        assertEquals("EP 2", request.playlist[1].displayName)
        assertEquals(ep3.toString(), request.playlist[2].uriString)
    }

    @Test
    fun parseSendMultipleBuildsPlaylist() {
        val v1 = TestUri("content://media/external/video/1")
        val v2 = TestUri("content://media/external/video/2")

        val request = ExternalPlaybackIntentParser.parseRaw(
            action = Intent.ACTION_SEND_MULTIPLE,
            dataUri = null,
            streamUris = listOf(v1, v2),
            title = "First Video",
        )!!

        assertEquals(v1, request.primaryUri)
        assertEquals(2, request.playlist.size)
        assertEquals(0, request.targetItemIndex)
        assertEquals("First Video", request.playlist[0].displayName)
        assertEquals("2", request.playlist[1].displayName)
    }

    @Test
    fun parseMissingPlayableUriReturnsNullAndNegativePositionIsIgnored() {
        assertNull(
            ExternalPlaybackIntentParser.parseRaw(
                action = Intent.ACTION_VIEW,
                dataUri = null,
            )
        )

        val request = ExternalPlaybackIntentParser.parseRaw(
            action = Intent.ACTION_VIEW,
            dataUri = TestUri("file:///sdcard/a.mp4"),
            positionMs = -1L,
        )!!
        assertNull(request.startPositionMs)
    }

    @Test
    fun buildResultValuesMapsCompletionAndClampsDuration() {
        assertEquals(
            Triple("user", 45_000, 120_000),
            ExternalPlaybackIntentParser.buildResultValues(
                completed = false,
                positionMs = 45_000L,
                durationMs = 120_000L,
            ),
        )
        assertEquals(
            Triple("playback_completion", 120_000, 120_000),
            ExternalPlaybackIntentParser.buildResultValues(
                completed = true,
                positionMs = 120_000L,
                durationMs = 120_000L,
            ),
        )
    }

    @Test
    fun parseDownloadUrlExtractsFilenameWhenTitleExtraMissing() {
        val uri = TestUri(
            "https://dl.example.com/download/?fid=abc&filename=Dune.Part.Two.2024.2160p.mkv"
        )
        val request = ExternalPlaybackIntentParser.parseRaw(
            action = Intent.ACTION_VIEW,
            dataUri = uri,
            title = null,
        )!!

        assertEquals("Dune.Part.Two.2024.2160p.mkv", request.title)
    }
}
