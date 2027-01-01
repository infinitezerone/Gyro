package dev.gyro.feature.player.component.sheet

import dev.gyro.core.playback.session.PlaylistRepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSheetNavigationTest {

    @Test
    fun allSubRoutesSitDirectlyUnderHubWithinTwoLevels() {
        assertNull(PlayerSheetRoute.SETTINGS_HUB.parent)
        val subRoutes = listOf(
            PlayerSheetRoute.VIDEO,
            PlayerSheetRoute.QUALITY,
            PlayerSheetRoute.AUDIO,
            PlayerSheetRoute.SUBTITLES,
            PlayerSheetRoute.SPEED,
            PlayerSheetRoute.SLEEP_TIMER,
            PlayerSheetRoute.STATS_INFO,
            PlayerSheetRoute.PLAYLIST,
            PlayerSheetRoute.CHAPTERS,
        )
        subRoutes.forEach { route ->
            assertEquals(PlayerSheetRoute.SETTINGS_HUB, route.parent)
        }
        assertEquals(PlayerSheetRoute.SUBTITLES, PlayerSheetRoute.ONLINE_SUBTITLES.parent)
        assertEquals(PlayerSheetRoute.SUBTITLES, PlayerSheetRoute.AI_SUBTITLES.parent)
        assertEquals(PlayerSheetRoute.DANMAKU, PlayerSheetRoute.DANMAKU_SEARCH.parent)
        assertEquals(PlayerSheetRoute.DANMAKU, PlayerSheetRoute.DANMAKU_SERVICE.parent)
    }

    @Test
    fun navStatePushesForwardWithoutDuplicatingCurrentPage() {
        val nav = SheetNavState(PlayerSheetRoute.SETTINGS_HUB)
        assertEquals(PlayerSheetRoute.SETTINGS_HUB, nav.current)

        nav.push(PlayerSheetRoute.VIDEO)
        assertEquals(PlayerSheetRoute.VIDEO, nav.current)

        // Tapping the same entry again keeps the current page unchanged.
        nav.push(PlayerSheetRoute.VIDEO)
        assertEquals(PlayerSheetRoute.VIDEO, nav.current)

        nav.push(PlayerSheetRoute.SUBTITLES)
        assertEquals(PlayerSheetRoute.SUBTITLES, nav.current)
    }

    @Test
    fun nextPlaylistRepeatModeCyclesAllFourModes() {
        assertEquals(
            PlaylistRepeatMode.SEQUENTIAL,
            nextPlaylistRepeatMode(PlaylistRepeatMode.STOP),
        )
        assertEquals(
            PlaylistRepeatMode.LOOP_ALL,
            nextPlaylistRepeatMode(PlaylistRepeatMode.SEQUENTIAL),
        )
        assertEquals(
            PlaylistRepeatMode.LOOP_ONE,
            nextPlaylistRepeatMode(PlaylistRepeatMode.LOOP_ALL),
        )
        assertEquals(
            PlaylistRepeatMode.STOP,
            nextPlaylistRepeatMode(PlaylistRepeatMode.LOOP_ONE),
        )
    }
}
