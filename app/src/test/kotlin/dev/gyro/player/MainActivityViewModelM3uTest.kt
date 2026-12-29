package dev.gyro.player

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.model.UserSettings
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.testing.rules.MockUriRule
import dev.gyro.player.external.ExternalPlaybackIntentParser
import dev.gyro.player.external.ExternalPlaybackRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainActivityViewModelM3uTest {

    @get:Rule
    val mockUriRule = MockUriRule()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun externalM3uPlaylistExpandsToFromPlaylistSource() {
        val settingsRepo = mockk<SettingsRepository>()
        every { settingsRepo.settings } returns MutableStateFlow(UserSettings())
        val session = mockk<PlaybackSession>(relaxed = true)
        val m3uBody = """
            #EXTM3U
            #EXTINF:-1,Channel One
            https://cdn.example.com/ch1.ts
            #EXTINF:-1,Channel Two
            https://cdn.example.com/ch2.ts
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) = M3uDocument(
                suggestedTitle = "channels",
                parsed = M3uPlaylistParser.parse(m3uBody),
            )

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                loadFromUri(TestUri(url))
        }

        val vm = MainActivityViewModel(settingsRepo, session, m3uRepo)
        val sourceSlot = slot<PlaybackSource>()
        every { session.load(capture(sourceSlot)) } returns null
        var resolvedUri: Uri? = null

        vm.onExternalRequest(
            ExternalPlaybackRequest(
                primaryUri = TestUri("content://downloads/channels.m3u"),
                mimeType = "audio/x-mpegurl",
            )
        ) { resolvedUri = it }

        verify(exactly = 1) { session.load(any()) }
        val loaded = sourceSlot.captured
        assertTrue(loaded is PlaybackSource.FromPlaylist)
        val playlist = (loaded as PlaybackSource.FromPlaylist).playlist
        assertEquals(2, playlist.size)
        assertEquals("Channel One", playlist[0].displayName)
        assertEquals("Channel Two", playlist[1].displayName)
        assertEquals("https://cdn.example.com/ch1.ts", resolvedUri.toString())
        assertFalse(vm.isResolvingExternalRequest.value)
    }

    @Test
    fun externalM3uMimeWithCharsetIsDetected() {
        val request = ExternalPlaybackRequest(
            primaryUri = TestUri("content://downloads/document/42"),
            mimeType = "audio/x-mpegurl; charset=utf-8",
        )
        assertTrue(ExternalPlaybackIntentParser.isExternalM3uRequest(request))
    }

    @Test
    fun externalHlsMediaPlaylistFallsBackToSingleSource() {
        val settingsRepo = mockk<SettingsRepository>()
        every { settingsRepo.settings } returns MutableStateFlow(UserSettings())
        val session = mockk<PlaybackSession>(relaxed = true)
        val hlsBody = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg0.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) = M3uDocument(
                suggestedTitle = "stream",
                parsed = M3uPlaylistParser.parse(hlsBody),
            )

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                M3uDocument("stream", M3uPlaylistParser.parse(hlsBody, url), url)
        }

        val vm = MainActivityViewModel(settingsRepo, session, m3uRepo)
        val sourceSlot = slot<PlaybackSource>()
        every { session.load(capture(sourceSlot)) } returns null

        vm.onExternalRequest(
            ExternalPlaybackRequest(
                primaryUri = TestUri("https://cdn.example.com/live/index.m3u8"),
                mimeType = "application/vnd.apple.mpegurl",
            )
        )

        verify(exactly = 1) { session.load(any()) }
        assertTrue(sourceSlot.captured is PlaybackSource.Single)
    }
}
