package dev.gyro.feature.player

import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendFailure
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlayerUiStateTest {

    private val itemA = VideoMediaItem(1L, "file:///a.mp4", "A", 1000L, 10L, 0, 0, 0L, "F")
    private val itemB = VideoMediaItem(2L, "file:///b.mp4", "B", 2000L, 20L, 0, 0, 0L, "F")

    @Test
    fun `placeholder state is not hydrated`() {
        assertFalse(PlayerPlaybackUiState().isHydrated)
    }

    @Test
    fun `snapshot fields and session extras project into ui state`() {
        val snapshot = PlaybackSnapshot(
            playbackState = PlaybackState.READY,
            isPlaying = true,
            mediaTitle = "Episode 1",
            durationMs = 60_000L,
            hwdecCurrent = "mediacodec",
            speed = 1.5f,
            abLoopASeconds = 2.0,
            abLoopBSeconds = 5.0,
            missingSubtitleFonts = listOf("Font A"),
        )
        val extras = PlayerPlaybackExtras(
            failureReason = PlaybackFailureReason.Unknown,
            suppressedAutoSkipKinds = setOf(SkipSegmentKind.INTRO),
            mpvConfOverriddenKeys = setOf("speed"),
            renderBackendState = RenderBackendState(fellBack = true),
            castSessionState = CastSessionState.Disconnected,
            playlistItems = listOf(itemA, itemB),
            playlistIndex = 0,
            playlistRepeatMode = PlaylistRepeatMode.LOOP_ALL,
        )

        val ui = snapshot.toPlayerPlaybackUiState(extras)

        assertTrue(ui.isHydrated)
        assertEquals(snapshot, ui.snapshot)
        assertEquals(PlaybackState.READY, ui.snapshot.playbackState)
        assertTrue(ui.snapshot.isPlaying)
        assertEquals("Episode 1", ui.snapshot.mediaTitle)
        assertEquals(60_000L, ui.snapshot.durationMs)
        assertEquals(HwdecMode.HARDWARE_DIRECT, ui.snapshot.hwdecMode)
        assertEquals(1.5f, ui.snapshot.speed)
        assertEquals(2.0, ui.snapshot.abLoopASeconds, 0.0)
        assertEquals(5.0, ui.snapshot.abLoopBSeconds, 0.0)
        assertEquals(listOf("Font A"), ui.snapshot.missingSubtitleFonts)
        assertEquals(PlaybackFailureReason.Unknown, ui.failureReason)
        assertEquals(setOf(SkipSegmentKind.INTRO), ui.suppressedAutoSkipKinds)
        assertEquals(setOf("speed"), ui.mpvConfOverriddenKeys)
        assertEquals(RenderBackendNotice.FellBack, ui.renderBackendNotice)
        assertEquals(PlaylistRepeatMode.LOOP_ALL, ui.playlist.repeatMode)
        assertEquals(0, ui.playlist.currentIndex)
        assertTrue(ui.playlist.hasNext)
    }

    @Test
    fun `render backend failure maps to notice with switch capability only for gpu next`() {
        val snapshot = PlaybackSnapshot()
        val gpuNext = snapshot.toPlayerPlaybackUiState(
            PlayerPlaybackExtras(
                renderBackendState = RenderBackendState(
                    failure = RenderBackendFailure(errorCode = -13, attempted = RenderBackendMode.GPU_NEXT),
                ),
            ),
        )
        assertEquals(
            RenderBackendNotice.Failed(errorCode = -13, canSwitchToGpu = true),
            gpuNext.renderBackendNotice,
        )

        val gpu = snapshot.toPlayerPlaybackUiState(
            PlayerPlaybackExtras(
                renderBackendState = RenderBackendState(
                    failure = RenderBackendFailure(errorCode = -13, attempted = RenderBackendMode.GPU),
                ),
            ),
        )
        assertEquals(
            RenderBackendNotice.Failed(errorCode = -13, canSwitchToGpu = false),
            gpu.renderBackendNotice,
        )
    }

    @Test
    fun `playlist hasNext is false on empty list, missing cursor or last item`() {
        assertFalse(PlayerPlaylistUiState().hasNext)
        assertFalse(PlayerPlaylistUiState(items = listOf(itemA), currentIndex = 0).hasNext)
        assertFalse(PlayerPlaylistUiState(items = listOf(itemA, itemB), currentIndex = 1).hasNext)
        assertFalse(PlayerPlaylistUiState(items = listOf(itemA, itemB), currentIndex = -1).hasNext)
        assertTrue(PlayerPlaylistUiState(items = listOf(itemA, itemB), currentIndex = 0).hasNext)
    }

    @Test
    fun `settings hub projection maps playback, settings and sleep timer`() {
        val snapshot = PlaybackSnapshot(
            playbackState = PlaybackState.READY,
            mediaTitle = "Episode 1",
            durationMs = 60_000L,
            hwdecCurrent = "mediacodec",
            speed = 1.5f,
        )
        val playback = snapshot.toPlayerPlaybackUiState(
            PlayerPlaybackExtras(
                playlistItems = listOf(itemA, itemB),
                playlistIndex = 0,
                playlistRepeatMode = PlaylistRepeatMode.LOOP_ALL,
            ),
        )
        val hub = toPlayerSettingsHubUiState(
            playback = playback,
            settings = UserSettings(
                backgroundAudio = true,
                subtitleFontFamily = "Noto",
                danmakuEnabled = true,
                screenshotIncludeSubtitles = false,
            ),
            mediaInfo = null,
            danmakuState = DanmakuUiState(),
            sleepTimer = PlayerSleepTimerUiState(
                mode = SleepTimerMode.AfterDuration(900L),
                secondsRemaining = 900L,
            ),
        )

        assertEquals(1.5f, hub.currentSpeed)
        assertEquals(PlaylistRepeatMode.LOOP_ALL, hub.playlistRepeatMode)
        assertEquals(SleepTimerMode.AfterDuration(900L), hub.sleepTimerMode)
        assertEquals(900L, hub.sleepTimerSecondsRemaining)
        assertEquals(60_000L, hub.durationMs)
        assertTrue(hub.backgroundAudio)
        assertFalse(hub.screenshotIncludeSubtitles)
        assertEquals("Noto", hub.subtitleFontFamily)
        assertTrue(hub.danmakuEnabled)
    }

    @Test
    fun `panel projections map playlist, subtitles, stats and online state`() {
        val snapshot = PlaybackSnapshot(
            mediaTitle = "Episode 1",
            durationMs = 60_000L,
            hwdecCurrent = "mediacodec",
        )
        val playback = snapshot.toPlayerPlaybackUiState(
            PlayerPlaybackExtras(
                playlistItems = listOf(itemA, itemB),
                playlistIndex = 0,
                playlistRepeatMode = PlaylistRepeatMode.LOOP_ALL,
            ),
        )
        val timeline = PlayerTimelineUiState(timePosMs = 12_345L, bufferedPosMs = 20_000L)
        val playlistPanel = toPlayerPlaylistPanelUiState(
            playback = playback,
            playlistProgress = emptyMap(),
            timeline = timeline,
        )
        assertEquals(listOf(itemA, itemB), playlistPanel.playlist)
        assertEquals(0, playlistPanel.currentPlaylistIndex)
        assertEquals(12_345L, playlistPanel.currentTimePosMs)
        assertEquals(60_000L, playlistPanel.durationMs)

        val fonts = listOf(SubtitleFont("Arial.ttf", 1024L, null, "Arial"))
        val subtitlePanel = toPlayerSubtitleSettingsPanelUiState(
            playback = playback,
            settings = UserSettings(subtitleFontFamily = "Arial"),
            subtitleFolderCoverage = SubtitleFolderCoverage(isCovered = false),
            subtitleFonts = fonts,
        )
        assertFalse(subtitlePanel.isSubtitleFolderCovered)
        assertEquals("Arial", subtitlePanel.subtitleFontFamily)
        assertEquals(fonts, subtitlePanel.subtitleFonts)

        val statsPanel = toPlayerMediaInfoStatsPanelUiState(
            playback = playback,
            mediaInfo = null,
            mpvVersion = "0.38.0",
        )
        assertEquals("Episode 1", statsPanel.mediaInfo?.title)
        assertEquals("mediacodec", statsPanel.mediaInfo?.hwdecCurrent)
        assertEquals("0.38.0", statsPanel.mpvVersion)

        val videoPanel = toPlayerVideoSettingsPanelUiState(
            playback = playback,
            customShaders = listOf(File("shader.glsl")),
        )
        assertEquals(listOf(File("shader.glsl")), videoPanel.customShaders)

        val online = OnlineSubtitleUiState(query = "sub")
        val onlinePanel = toPlayerOnlineSubtitlePanelUiState(
            playback = playback,
            mediaInfo = null,
            onlineSubtitleState = online,
        )
        assertEquals("Episode 1", onlinePanel.mediaTitle)
        assertEquals(online, onlinePanel.onlineSubtitleState)
    }
}
