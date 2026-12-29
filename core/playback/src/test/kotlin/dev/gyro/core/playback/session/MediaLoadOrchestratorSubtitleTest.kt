package dev.gyro.core.playback.session

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.model.PersistedExternalSubtitle
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.api.controller.TrackController
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class MediaLoadOrchestratorSubtitleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loadSubtitlesForSession_sortsCompanionsImportsContentUriAndRespectsSavedOffState() =
        runTest(StandardTestDispatcher()) {
            val videoUri = TestUri("content://media/external/video/media/10")
            val engSubUri = TestUri("content://media/external/file/1")
            val chsSubUri = TestUri("content://media/external/file/2")

            val engFile = tempFolder.newFile("eng111.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n") }
            val chsFile = tempFolder.newFile("chs222.ass").apply { writeText("[Script Info]\n") }
            val engPersisted = PersistedExternalSubtitle(engFile.name, "movie.eng.srt")
            val chsPersisted = PersistedExternalSubtitle(chsFile.name, "movie.chs.ass")

            val trackManager = mockk<TrackController>(relaxed = true)
            val engine = mockk<PlayerEngine>(relaxed = true) {
                every { currentUri } returns MutableStateFlow(videoUri)
                every { playbackState } returns MutableStateFlow(PlaybackState.READY)
                every { state } returns MutableStateFlow(
                    PlaybackSnapshot(
                        currentUri = videoUri,
                        session = SessionPhase.Loaded(videoUri.toString()),
                        playbackState = PlaybackState.READY,
                    ),
                )
                every { this@mockk.trackManager } returns trackManager
            }
            val subtitleRepo = mockk<SubtitleRepository>(relaxed = true) {
                coEvery { findCompanionSubtitles(videoUri, "movie.mkv") } returns listOf(engSubUri, chsSubUri)
            }
            val store = mockk<ExternalSubtitleStore>(relaxed = true) {
                coEvery { importFromUri(engSubUri, null) } returns engPersisted
                coEvery { importFromUri(chsSubUri, null) } returns chsPersisted
                every { resolveFile(engPersisted) } returns engFile
                every { resolveFile(chsPersisted) } returns chsFile
            }
            val orchestrator = MediaLoadOrchestrator(
                engine = engine,
                mediaRepository = mockk<MediaRepository>(relaxed = true),
                historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true),
                settingsRepository = mockk<SettingsRepository>(relaxed = true),
                subtitleRepository = subtitleRepo,
                serviceLauncher = mockk<PlaybackServiceLauncher>(relaxed = true),
                saveProgressUseCase = mockk<SavePlaybackProgressUseCase>(relaxed = true),
                sessionStateHolder = PlaybackSessionStateHolder(),
                playlistStateHolder = PlaylistStateHolder(),
                trackPreferenceHolder = SessionTrackPreferenceHolder(),
                scope = backgroundScope,
                externalSubtitleStore = store,
                downloadRepository = mockk<DownloadRepository>(relaxed = true),
            )

            // Chinese companion selected first, English attached unselected, duplicate saved sub skipped.
            orchestrator.loadSubtitlesForSession(
                targetUri = videoUri,
                resolvedTitle = "movie.mkv",
                subAutoLoad = true,
                savedExternalSubs = listOf(chsPersisted),
                externalSubtitles = emptyList(),
                savedSubTrackId = null,
                isCurrentLoad = { true },
            )

            verify(exactly = 1) {
                trackManager.addSubtitle(path = chsFile.absolutePath, select = true, title = "movie.chs.ass")
            }
            verify(exactly = 1) {
                trackManager.addSubtitle(path = engFile.absolutePath, select = false, title = "movie.eng.srt")
            }

            // When user previously turned off subtitles (savedSubTrackId == 0), none should be auto-selected.
            orchestrator.loadSubtitlesForSession(
                targetUri = videoUri,
                resolvedTitle = "movie.mkv",
                subAutoLoad = true,
                savedExternalSubs = emptyList(),
                externalSubtitles = emptyList(),
                savedSubTrackId = 0,
                isCurrentLoad = { true },
            )
            verify(exactly = 1) {
                trackManager.addSubtitle(path = chsFile.absolutePath, select = false, title = "movie.chs.ass")
            }
        }
}
