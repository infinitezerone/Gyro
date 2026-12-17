package dev.gyro.core.domain.cast

import android.net.Uri
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.session.DefaultPlaybackSession
import dev.gyro.core.domain.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastMediaResolver
import dev.gyro.core.model.CastMediaTarget
import dev.gyro.core.model.CastPositionInfo
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.UserSettings
import dev.gyro.core.network.cast.CastMediaServer
import dev.gyro.core.network.cast.DlnaControlClient
import dev.gyro.core.network.cast.DlnaDiscovery
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultPlaybackSessionCastTest {

    private val tv = CastDevice(
        id = "uuid:tv-1",
        name = "Living Room TV",
        host = "192.168.1.50",
        locationUrl = "http://192.168.1.50:49152/descr.xml",
        avTransportControlUrl = "http://192.168.1.50:49152/av",
    )

    private fun mockUri(uriString: String): Uri = mockk {
        every { this@mockk.toString() } returns uriString
        every { lastPathSegment } returns uriString.substringAfterLast('/')
    }

    @Test
    fun `PlaybackSession projects cast state, routes transport controls, and tears down cast on endSession`() =
        runTest(StandardTestDispatcher()) {
            val engineUri = MutableStateFlow<Uri?>(mockUri("https://example.com/movie.mp4"))
            val enginePos = MutableStateFlow(5_000L)
            val enginePlaying = MutableStateFlow(false)
            val enginePlaybackState = MutableStateFlow(PlaybackState.READY)
            val engineSnapshot = MutableStateFlow(
                PlaybackSnapshot(
                    mediaTitle = "Movie",
                    durationMs = 300_000L,
                    playbackState = PlaybackState.READY,
                )
            )
            val engine = mockk<PlayerEngine>(relaxed = true) {
                every { currentUri } returns engineUri
                every { timePosMs } returns enginePos
                every { bufferedPosMs } returns MutableStateFlow(0L)
                every { isPlaying } returns enginePlaying
                every { playbackState } returns enginePlaybackState
                every { state } returns engineSnapshot
                every { diagnostics } returns MutableStateFlow(PlaybackDiagnostics())
                every { renderBackendState } returns MutableStateFlow(RenderBackendState())
                every { facts } returns MutableSharedFlow()
            }
            val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
                every { settings } returns flowOf(UserSettings())
            }
            val historyRepo = mockk<PlaybackHistoryRepository>(relaxed = true)
            val serviceLauncher = mockk<PlaybackServiceLauncher>(relaxed = true)
            val resolver = mockk<CastMediaResolver>()
            coEvery { resolver.resolveForCast(any(), any(), any(), any()) } returns CastMediaTarget(
                url = "https://example.com/movie.mp4",
                mimeType = "video/mp4",
                title = "Movie",
                isProxied = false,
            )
            val controlClient = mockk<DlnaControlClient>(relaxed = true)
            coEvery { controlClient.getTransportInfo(tv) } returns CastTransportState.PLAYING
            coEvery { controlClient.getPositionInfo(tv) } returns CastPositionInfo(120_000L, 600_000L)
            val mediaServer = mockk<CastMediaServer>(relaxed = true)

            val castController = DefaultCastController(
                dlnaDiscovery = mockk<DlnaDiscovery>(relaxed = true),
                dlnaControlClient = controlClient,
                castMediaResolver = resolver,
                castMediaServer = mediaServer,
                scope = backgroundScope,
                serviceLauncher = serviceLauncher,
            )

            val session = DefaultPlaybackSession(
                engine = engine,
                mediaRepository = mockk<MediaRepository>(relaxed = true),
                historyRepository = historyRepo,
                settingsRepository = settingsRepo,
                mpvConfigRepository = MpvConfigRepository.Empty,
                subtitleRepository = mockk<SubtitleRepository>(relaxed = true),
                thumbnailRepository = mockk<ThumbnailRepository>(relaxed = true),
                serviceLauncher = serviceLauncher,
                saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
                scope = backgroundScope,
                castController = castController,
            )

            session.cast.castCurrentMedia(tv)
            runCurrent()

            // Transport calls route to DLNA while connected, and projected flows reflect remote state.
            session.play()
            session.seekTo(80_000L)
            runCurrent()
            assertTrue(session.isPlaying.value)
            assertEquals(PlaybackState.READY, session.playbackState.value)
            assertEquals(80_000L, session.timePosMs.value)
            assertEquals(80_000L, session.state.value.let { session.timePosMs.value })
            coVerify(atLeast = 1) { controlClient.play(tv) }
            coVerify(exactly = 1) { controlClient.seek(tv, 80_000L) }
            verify(exactly = 0) { engine.play() }

            // Loading a different source tears down active cast first.
            session.load(PlaybackSource.Single(mockUri("https://example.com/other.mp4"), "Other"))
            runCurrent()
            assertEquals(CastSessionState.Disconnected, session.cast.sessionState.value)
            coVerify(exactly = 1) { controlClient.stop(tv) }
            verify(exactly = 1) { mediaServer.stop() }

            // Reconnect and verify endSession stops cast + service even if local session was not active.
            session.cast.castCurrentMedia(tv)
            runCurrent()
            assertTrue(session.cast.sessionState.value is CastSessionState.Connected)

            session.endSession(SessionEndReason.USER_EXIT)
            runCurrent()
            assertEquals(CastSessionState.Disconnected, session.cast.sessionState.value)
            verify(atLeast = 1) { serviceLauncher.stop() }
        }
}
