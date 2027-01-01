package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.UserSettings
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultPlaybackSessionHwdecScopeTest {

    @Test
    fun explicitHwdecOverride_persistsAcrossLoadsAndRestoresDefaultOnEndSession() = runTest {
        val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val ep1 = mockk<Uri> {
                every { this@mockk.toString() } returns "file:///movies/ep1.mkv"
                every { lastPathSegment } returns "ep1.mkv"
                every { scheme } returns "file"
            }
            val ep2 = mockk<Uri> {
                every { this@mockk.toString() } returns "file:///movies/ep2.mkv"
                every { lastPathSegment } returns "ep2.mkv"
                every { scheme } returns "file"
            }
            val configuredSettings = mutableListOf<UserSettings>()
            val engine = mockk<PlayerEngine>(relaxed = true) {
                every { currentUri } returns MutableStateFlow(null)
                every { timePosMs } returns MutableStateFlow(0L)
                every { bufferedPosMs } returns MutableStateFlow(0L)
                every { isPlaying } returns MutableStateFlow(false)
                every { playbackState } returns MutableStateFlow(PlaybackState.IDLE)
                every { state } returns MutableStateFlow(PlaybackSnapshot())
                every { diagnostics } returns MutableStateFlow(PlaybackDiagnostics())
                every { renderBackendState } returns MutableStateFlow(RenderBackendState())
                every { facts } returns MutableSharedFlow()
                every { configure(any(), any()) } answers {
                    configuredSettings += secondArg<UserSettings>()
                }
            }
            val settingsFlow = MutableStateFlow(
                UserSettings(defaultHwdec = HwdecMode.HARDWARE_DIRECT.persistedKey),
            )
            val session = DefaultPlaybackSession(
                engine = engine,
                mediaRepository = mockk<MediaRepository>(relaxed = true) {
                    coEvery { getDisplayName(any()) } returns "Episode"
                    every { observeVideos() } returns MutableStateFlow(null)
                },
                historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
                    coEvery { getProgress(any()) } returns null
                },
                settingsRepository = mockk<SettingsRepository>(relaxed = true) {
                    every { settings } returns settingsFlow
                },
                mpvConfigRepository = MpvConfigRepository.Empty,
                subtitleRepository = mockk<SubtitleRepository>(relaxed = true),
                thumbnailRepository = mockk<ThumbnailRepository>(relaxed = true),
                serviceLauncher = mockk<PlaybackServiceLauncher>(relaxed = true),
                saveProgressUseCase = mockk<SavePlaybackProgressUseCase>(relaxed = true),
                scope = sessionScope,
            )

            runCurrent()
            session.load(PlaybackSource.Single(uri = ep1))
            runCurrent()

            // User switches decoder for this session.
            session.setHwdec(HwdecMode.SOFTWARE)
            verify(exactly = 1) { engine.setHwdec(HwdecMode.SOFTWARE) }

            // Switching to episode 2 keeps the session override and must not restore default hwdec.
            session.load(PlaybackSource.UriItem(uri = ep2))
            runCurrent()
            verify(exactly = 0) { engine.setHwdec(HwdecMode.HARDWARE_DIRECT) }

            // A subsequent settings emission keeps the active session override intact.
            settingsFlow.value = settingsFlow.value.copy(ambientMode = true)
            runCurrent()
            verify(atLeast = 1) { engine.configure(any(), any()) }
            assertEquals(HwdecMode.SOFTWARE.persistedKey, configuredSettings.last().defaultHwdec)

            // Ending the session restores the configured global default before stopping the engine.
            session.endSession(SessionEndReason.USER_EXIT)
            verify(exactly = 1) { engine.setHwdec(HwdecMode.HARDWARE_DIRECT) }
            verify(exactly = 1) { engine.stop() }
        } finally {
            sessionScope.cancel()
        }
    }
}
