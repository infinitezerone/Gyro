package dev.gyro.player.navigation

import android.net.TestUri
import android.net.Uri
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.gyro.core.model.SearchScope
import dev.gyro.core.navigation.Screen
import dev.gyro.core.navigation.UriSerializer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GyroAppStateTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    @Before
    fun setUp() {
        UriSerializer.uriParser = { str -> TestUri(str) }
    }

    @After
    fun tearDown() {
        UriSerializer.uriParser = { str -> Uri.parse(str) }
    }

    @Test
    fun navigateToPlayer_pushesPlayerWhenNotPresent() {
        val backStack = NavBackStack<NavKey>(Screen.Local)
        val appState = GyroAppState(backStack, testScope)

        val uri = TestUri("file:///test/video1.mp4")
        appState.navigateToPlayer(uri)

        assertEquals(2, backStack.size)
        assertEquals(Screen.Local, backStack[0])
        assertEquals(Screen.Player(uri), backStack[1])
        assertTrue(appState.isPlayerOnStack)
    }

    @Test
    fun navigateToPlayer_replacesTopWhenAlreadyOnPlayer_singleTop() {
        val uri1 = TestUri("file:///test/video1.mp4")
        val uri2 = TestUri("file:///test/video2.mp4")
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Player(uri1))
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToPlayer(uri2)

        // Stack size must remain 2 (single-top replacement, no duplicate Player stacking)
        assertEquals(2, backStack.size)
        assertEquals(Screen.Local, backStack[0])
        assertEquals(Screen.Player(uri2), backStack[1])
    }

    @Test
    fun navigateToPlayer_ignoresWhenSameUriAlreadyTop() {
        val uri = TestUri("file:///test/video1.mp4")
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Player(uri))
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToPlayer(uri)

        assertEquals(2, backStack.size)
        assertEquals(Screen.Player(uri), backStack[1])
    }

    @Test
    fun popBack_popsUntilRoot() {
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Settings)
        val appState = GyroAppState(backStack, testScope)

        val popped = appState.popBack()
        assertEquals(Screen.Settings, popped)
        assertEquals(1, backStack.size)

        // At root, popBack returns null without removing root
        val poppedRoot = appState.popBack()
        assertNull(poppedRoot)
        assertEquals(1, backStack.size)
        assertEquals(Screen.Local, backStack[0])
    }

    @Test
    fun navigateToSettings_pushesSettings() {
        val backStack = NavBackStack<NavKey>(Screen.Local)
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToSettings()

        assertEquals(2, backStack.size)
        assertEquals(Screen.Settings, backStack[1])
        assertFalse(appState.isPlayerOnStack)
    }

    @Test
    fun navigateToDownloads_pushesDownloadsAndAvoidsConsecutiveDuplicate() {
        val backStack = NavBackStack<NavKey>(Screen.Local)
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToDownloads()
        assertEquals(listOf(Screen.Local, Screen.Downloads), backStack.toList())

        appState.navigateToDownloads()
        assertEquals(listOf(Screen.Local, Screen.Downloads), backStack.toList())
    }

    @Test
    fun navigateToVideoRenderingSettings_pushesRenderingRoute() {
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Settings)
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToVideoRenderingSettings()

        assertEquals(3, backStack.size)
        assertEquals(Screen.VideoRenderingSettings, backStack[2])
        assertFalse(appState.isPlayerOnStack)
    }

    @Test
    fun navigateToAudioSettings_pushesAudioRoute() {
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Settings)
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToAudioSettings()

        assertEquals(3, backStack.size)
        assertEquals(Screen.AudioSettings, backStack[2])
        assertFalse(appState.isPlayerOnStack)
    }

    @Test
    fun navigateToSubtitleSettings_pushesSubtitleRoute() {
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Settings)
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToSubtitleSettings()

        assertEquals(3, backStack.size)
        assertEquals(Screen.SubtitleSettings, backStack[2])
        assertFalse(appState.isPlayerOnStack)
    }

    @Test
    fun navigateToSubtitleFonts_pushesFontsRoute() {
        val backStack = NavBackStack<NavKey>(Screen.Local, Screen.Settings, Screen.SubtitleSettings)
        val appState = GyroAppState(backStack, testScope)

        appState.navigateToSubtitleFonts()

        assertEquals(4, backStack.size)
        assertEquals(Screen.SubtitleFonts, backStack[3])
        assertFalse(appState.isPlayerOnStack)
    }

    @Test
    fun removePlayerScreens_removesPlayerAndPreservesNonPlayerEntries() {
        val uri1 = TestUri("file:///test/video1.mp4")

        val stackHomePlayer = NavBackStack<NavKey>(Screen.Local, Screen.Player(uri1))
        GyroAppState(stackHomePlayer, testScope).removePlayerScreens()
        assertEquals(listOf(Screen.Local), stackHomePlayer.toList())

        val stackOnlyPlayer = NavBackStack<NavKey>(Screen.Player(uri1))
        assertTrue(GyroAppState(stackOnlyPlayer, testScope).removePlayerScreens())
        assertEquals(listOf(Screen.Local), stackOnlyPlayer.toList())

        val stackExternalPlayer = NavBackStack<NavKey>(Screen.Player(uri1))
        assertFalse(
            GyroAppState(stackExternalPlayer, testScope, startedFromExternalIntent = true)
                .removePlayerScreens()
        )
        assertEquals(listOf(Screen.Player(uri1)), stackExternalPlayer.toList())

        val stackHomePlayerSettings = NavBackStack<NavKey>(Screen.Local, Screen.Player(uri1), Screen.Settings)
        assertTrue(GyroAppState(stackHomePlayerSettings, testScope).removePlayerScreens())
        assertEquals(listOf(Screen.Local, Screen.Settings), stackHomePlayerSettings.toList())
    }

    @Test
    fun removePlayerScreens_reAnchorsOnHomeWhenDetailScreenWouldBeRoot() {
        val uri1 = TestUri("file:///test/video1.mp4")

        val stackPlayerSettings = NavBackStack<NavKey>(Screen.Player(uri1), Screen.Settings)
        assertTrue(
            GyroAppState(stackPlayerSettings, testScope, startedFromExternalIntent = true)
                .removePlayerScreens()
        )
        assertEquals(listOf(Screen.Local, Screen.Settings), stackPlayerSettings.toList())

        val stackPlayerSettingsSub = NavBackStack<NavKey>(Screen.Player(uri1), Screen.Settings, Screen.SubtitleSettings)
        assertTrue(
            GyroAppState(stackPlayerSettingsSub, testScope, startedFromExternalIntent = true)
                .removePlayerScreens()
        )
        assertEquals(
            listOf(Screen.Local, Screen.Settings, Screen.SubtitleSettings),
            stackPlayerSettingsSub.toList(),
        )
    }

    @Test
    fun selectHomeDestination_switchesInPlaceAndClearsDetail() {
        val backStack = NavBackStack<NavKey>(Screen.Local)
        val appState = GyroAppState(backStack, testScope)

        appState.selectHomeDestination(Screen.Network, isTwoPane = false)
        assertEquals(listOf(Screen.Network), backStack.toList())

        appState.selectHomeDestination(Screen.Playlist, isTwoPane = false)
        assertEquals(listOf(Screen.Playlist), backStack.toList())

        // With an open detail pane in two-pane mode, switching clears the detail and swaps in-place
        val twoPaneStack = NavBackStack<NavKey>(Screen.Network, Screen.History())
        val twoPaneState = GyroAppState(twoPaneStack, testScope)
        twoPaneState.selectHomeDestination(Screen.Local, isTwoPane = true)
        assertEquals(listOf(Screen.Local), twoPaneStack.toList())
    }

    @Test
    fun historyAndBrowser_reuseSingleEntriesWithoutPingPongStacking() {
        // Home -> BrowserHistory -> Browser(url1) -> BrowserHistory -> Browser(url2)
        val fromHistoryStack = NavBackStack<NavKey>(Screen.Network, Screen.BrowserHistory)
        val fromHistoryState = GyroAppState(fromHistoryStack, testScope)

        fromHistoryState.openBrowserFromHistory("https://a.example/1")
        assertEquals(
            listOf(Screen.Network, Screen.BrowserHistory, Screen.Browser("https://a.example/1")),
            fromHistoryStack.toList(),
        )
        assertNull(fromHistoryState.pendingBrowserUrl)

        fromHistoryState.openBrowserHistoryFromBrowser()
        assertEquals(
            listOf(Screen.Network, Screen.BrowserHistory),
            fromHistoryStack.toList(),
        )

        // Home -> Browser(url1) -> BrowserHistory -> Browser(url2)
        val fromBrowserStack = NavBackStack<NavKey>(Screen.Network, Screen.Browser("https://a.example/1"))
        val fromBrowserState = GyroAppState(fromBrowserStack, testScope)

        fromBrowserState.openBrowserHistoryFromBrowser()
        assertEquals(
            listOf(Screen.Network, Screen.Browser("https://a.example/1"), Screen.BrowserHistory),
            fromBrowserStack.toList(),
        )

        fromBrowserState.openBrowserFromHistory("https://b.example/2")
        assertEquals(
            listOf(Screen.Network, Screen.Browser("https://a.example/1")),
            fromBrowserStack.toList(),
        )
        assertEquals("https://b.example/2", fromBrowserState.pendingBrowserUrl)
        assertEquals("https://b.example/2", fromBrowserState.consumePendingBrowserUrl())
        assertNull(fromBrowserState.pendingBrowserUrl)

        // Playback History remains separate from BrowserHistory
        val playbackHistoryStack = NavBackStack<NavKey>(
            Screen.Local,
            Screen.History(),
            Screen.Browser("https://a.example/1"),
        )
        val playbackHistoryState = GyroAppState(playbackHistoryStack, testScope)
        playbackHistoryState.openBrowserHistoryFromBrowser()
        assertEquals(
            listOf(
                Screen.Local,
                Screen.History(),
                Screen.Browser("https://a.example/1"),
                Screen.BrowserHistory,
            ),
            playbackHistoryStack.toList(),
        )
    }

    @Test
    fun openSearch_avoidsConsecutiveDuplicate() {
        val backStack = NavBackStack<NavKey>(Screen.Local)
        val appState = GyroAppState(backStack, testScope)

        appState.openSearch(scope = SearchScope.LOCAL)
        appState.openSearch(scope = SearchScope.LOCAL)
        assertEquals(
            listOf(Screen.Local, Screen.Search(scope = SearchScope.LOCAL)),
            backStack.toList(),
        )
    }
}
