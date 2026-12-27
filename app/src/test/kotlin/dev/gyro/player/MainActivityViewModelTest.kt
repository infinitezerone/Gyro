package dev.gyro.player

import android.net.TestUri
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.playback.model.PlaybackSessionInfo
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainActivityViewModelTest {

    private fun createViewModel(session: PlaybackSession): MainActivityViewModel {
        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns MutableStateFlow(UserSettings())
        }
        return MainActivityViewModel(
            settingsRepository = settingsRepository,
            session = session,
        )
    }

    @Test
    fun onPlayVideo_forwardsStartPositionOverrideWhenProvided() {
        val captured = mutableListOf<PlaybackSource>()
        val session = mockk<PlaybackSession>(relaxed = true) {
            every { sessionInfo } returns MutableStateFlow(PlaybackSessionInfo())
            every { load(capture(captured)) } returns null
        }
        val viewModel = createViewModel(session)
        val item = VideoMediaItem(
            id = 1L,
            uriString = "content://media/external/video/media/42",
            displayName = "Episode 1",
            durationMs = 120_000L,
            sizeBytes = 1024L,
            width = 1920,
            height = 1080,
            dateModified = 0L,
            folderName = "Shows",
        )

        viewModel.onPlayVideo(item, listOf(item))
        viewModel.onPlayVideo(item, listOf(item), startPositionOverrideMs = 0L)

        verify(exactly = 2) { session.load(any()) }
        val defaultSource = captured[0] as PlaybackSource.FromPlaylist
        val restartSource = captured[1] as PlaybackSource.FromPlaylist
        assertNull(defaultSource.startPositionOverrideMs)
        assertEquals(0L, restartSource.startPositionOverrideMs)
    }

    @Test
    fun onPlaySingleUri_forwardsStartPositionOverrideWhenProvided() {
        val captured = mutableListOf<PlaybackSource>()
        val session = mockk<PlaybackSession>(relaxed = true) {
            every { sessionInfo } returns MutableStateFlow(PlaybackSessionInfo())
            every { load(capture(captured)) } returns null
        }
        val viewModel = createViewModel(session)
        val uri = TestUri("gyrosmb://nas/movies/film.mkv")

        viewModel.onPlaySingleUri(uri, displayTitle = "film.mkv")
        viewModel.onPlaySingleUri(uri, displayTitle = "film.mkv", startPositionOverrideMs = 0L)

        verify(exactly = 2) { session.load(any()) }
        val defaultSource = captured[0] as PlaybackSource.Single
        val restartSource = captured[1] as PlaybackSource.Single
        assertNull(defaultSource.startPositionOverrideMs)
        assertEquals(0L, restartSource.startPositionOverrideMs)
        assertEquals("film.mkv", restartSource.displayTitle)
    }
}
