package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.model.PersistedExternalSubtitle
import dev.gyro.core.model.UserSettings
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.api.controller.TrackController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultPlaybackSessionSubtitleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun addExternalSubtitle_selectsExistingTrackInsteadOfAddingDuplicate() =
        runTest(StandardTestDispatcher()) {
            val mediaUri = mockk<Uri> {
                every { this@mockk.toString() } returns "file:///movies/demo.mkv"
                every { lastPathSegment } returns "demo.mkv"
            }
            val subUri = mockk<Uri> {
                every { this@mockk.toString() } returns "file:///subs/demo.srt"
                every { lastPathSegment } returns "demo.srt"
            }
            val persistedFile = tempFolder.newFile("abc12345.srt").apply {
                writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
            }
            val persisted = PersistedExternalSubtitle(
                fileName = persistedFile.name,
                title = "demo.srt",
            )
            val trackManager = mockk<TrackController>(relaxed = true)
            val tracksFlow = MutableStateFlow<List<TrackInfo>>(emptyList())
            val snapshotFlow = MutableStateFlow(
                PlaybackSnapshot(
                    mediaTitle = "demo",
                    durationMs = 60_000L,
                    playbackState = PlaybackState.READY,
                ),
            )
            val engine = mockk<PlayerEngine>(relaxed = true) {
                every { currentUri } returns MutableStateFlow(mediaUri)
                every { timePosMs } returns MutableStateFlow(0L)
                every { bufferedPosMs } returns MutableStateFlow(0L)
                every { isPlaying } returns MutableStateFlow(false)
                every { playbackState } returns MutableStateFlow(PlaybackState.READY)
                every { state } returns snapshotFlow
                every { diagnostics } returns MutableStateFlow(PlaybackDiagnostics())
                every { renderBackendState } returns MutableStateFlow(RenderBackendState())
                every { facts } returns MutableSharedFlow()
                every { this@mockk.trackManager } returns trackManager
            }
            val store = mockk<ExternalSubtitleStore>(relaxed = true) {
                coEvery { importFromUri(subUri, null) } returns persisted
                every { resolveFile(persisted) } returns persistedFile
            }
            val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
                every { settings } returns flowOf(UserSettings())
            }
            val session = DefaultPlaybackSession(
                engine = engine,
                mediaRepository = mockk<MediaRepository>(relaxed = true),
                historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true),
                settingsRepository = settingsRepo,
                mpvConfigRepository = mockk<MpvConfigRepository>(relaxed = true),
                subtitleRepository = mockk<SubtitleRepository>(relaxed = true),
                thumbnailRepository = mockk<ThumbnailRepository>(relaxed = true),
                serviceLauncher = mockk<PlaybackServiceLauncher>(relaxed = true),
                saveProgressUseCase = mockk<SavePlaybackProgressUseCase>(relaxed = true),
                scope = backgroundScope,
                externalSubtitleStore = store,
            )

            assertTrue(session.addExternalSubtitle(subUri))
            verify(exactly = 1) {
                trackManager.addSubtitle(
                    path = persistedFile.absolutePath,
                    select = true,
                    title = "demo.srt",
                )
            }

            // Simulate mpv reporting the mounted external track in state.tracks
            tracksFlow.value = listOf(
                TrackInfo(
                    id = 9,
                    type = TrackType.SUBTITLE,
                    title = "demo.srt",
                    lang = null,
                    isSelected = false,
                    isExternal = true,
                    externalFilename = persistedFile.absolutePath,
                ),
            )
            snapshotFlow.value = snapshotFlow.value.copy(tracks = tracksFlow.value)

            assertTrue(session.addExternalSubtitle(subUri))
            verify(exactly = 1) {
                trackManager.addSubtitle(
                    path = persistedFile.absolutePath,
                    select = true,
                    title = "demo.srt",
                )
            }
            verify(exactly = 1) {
                trackManager.selectTrack(TrackType.SUBTITLE, 9)
            }
        }

    @Test
    fun addExternalSubtitle_returnsFalseWhenStoreRejectsFile() =
        runTest(StandardTestDispatcher()) {
            val mediaUri = mockk<Uri> {
                every { this@mockk.toString() } returns "file:///movies/demo.mkv"
            }
            val badUri = mockk<Uri> {
                every { this@mockk.toString() } returns "file:///docs/bad.pdf"
            }
            val engine = mockk<PlayerEngine>(relaxed = true) {
                every { currentUri } returns MutableStateFlow(mediaUri)
                every { timePosMs } returns MutableStateFlow(0L)
                every { bufferedPosMs } returns MutableStateFlow(0L)
                every { isPlaying } returns MutableStateFlow(false)
                every { playbackState } returns MutableStateFlow(PlaybackState.READY)
                every { state } returns MutableStateFlow(PlaybackSnapshot())
                every { diagnostics } returns MutableStateFlow(PlaybackDiagnostics())
                every { renderBackendState } returns MutableStateFlow(RenderBackendState())
                every { facts } returns MutableSharedFlow()
            }
            val store = mockk<ExternalSubtitleStore>(relaxed = true) {
                coEvery { importFromUri(badUri, null) } returns null
            }
            val subtitleRepo = mockk<SubtitleRepository>(relaxed = true)
            val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
                every { settings } returns flowOf(UserSettings())
            }
            val session = DefaultPlaybackSession(
                engine = engine,
                mediaRepository = mockk<MediaRepository>(relaxed = true),
                historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true),
                settingsRepository = settingsRepo,
                mpvConfigRepository = mockk<MpvConfigRepository>(relaxed = true),
                subtitleRepository = subtitleRepo,
                thumbnailRepository = mockk<ThumbnailRepository>(relaxed = true),
                serviceLauncher = mockk<PlaybackServiceLauncher>(relaxed = true),
                saveProgressUseCase = mockk<SavePlaybackProgressUseCase>(relaxed = true),
                scope = backgroundScope,
                externalSubtitleStore = store,
            )

            assertFalse(session.addExternalSubtitle(badUri))
        }
}
