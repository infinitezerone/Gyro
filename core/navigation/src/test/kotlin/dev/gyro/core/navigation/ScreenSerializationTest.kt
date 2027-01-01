package dev.gyro.core.navigation

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.SearchScope
import dev.gyro.core.model.RemoteSourceType
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScreenSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
    }

    @Before
    fun setUp() {
        UriSerializer.uriParser = { str -> TestUri(str) }
    }

    @After
    fun tearDown() {
        UriSerializer.uriParser = { str -> Uri.parse(str) }
    }

    @Test
    fun testScreenSerializerRegistration() {
        val serializer = Screen.serializer()
        assertNotNull("Screen sealed serializer must be generated", serializer)
    }

    @Test
    fun testSerializeAndDeserialize_homeDestinations() {
        val destinations = listOf(Screen.Local, Screen.Network, Screen.Playlist)
        for (original in destinations) {
            val encoded = json.encodeToString(Screen.serializer(), original)
            val decoded = json.decodeFromString(Screen.serializer(), encoded)
            assertEquals(original, decoded)
            assertTrue(decoded.isHomeDestination)
        }
    }

    @Test
    fun testSerializeAndDeserialize_playerWithUri() {
        val testUri = TestUri("content://media/external/video/media/42")
        val original: Screen = Screen.Player(testUri)
        val encoded = json.encodeToString(Screen.serializer(), original)
        assertTrue(encoded.contains("Player"))
        assertTrue(encoded.contains("content://media/external/video/media/42"))

        val decoded = json.decodeFromString(Screen.serializer(), encoded)
        assertTrue(decoded is Screen.Player)
        assertEquals(testUri.toString(), (decoded as Screen.Player).uri.toString())
    }

    @Test
    fun testSerializeAndDeserialize_allOtherDestinations() {
        val routes: List<Screen> = listOf(
            Screen.Settings,
            Screen.FolderManagement,
            Screen.StorageManagement,
            Screen.BackupRestore,
            Screen.About,
            Screen.DebugMenu,
            Screen.LocalPlaylists,
            Screen.MpvConfigEditor,
            Screen.GestureSettings,
            Screen.VideoRenderingSettings,
            Screen.AudioSettings,
            Screen.SubtitleSettings,
            Screen.DanmakuSettings,
            Screen.SubtitleFonts,
            Screen.AiSubtitleSettings,
            Screen.FolderDetail(FolderId("ms:Movies")),
            Screen.FolderDetail(null),
            Screen.Search(FolderId("ms:Anime")),
            Screen.Search(null),
            // Non-LOCAL scopes must round-trip completely, otherwise Navigation 3 falls back to local search after save/restore.
            Screen.Search(scope = SearchScope.PLAYLIST),
            Screen.Search(FolderId("ms:Anime"), SearchScope.PLAYLIST),
            Screen.RemoteSourceEditor(),
            Screen.RemoteSourceEditor(sourceId = "dav-1"),
            Screen.RemoteSourceEditor(
                initialType = RemoteSourceType.WEBDAV,
                browseAfterSave = false,
            ),
            Screen.Browser(),
            Screen.Browser(initialUrl = "https://example.com/watch"),
            Screen.BrowserHistory,
            Screen.History(),
            Screen.History(initialFilter = HistoryPlaybackFilter.REMOTE),
        )

        assertEquals(HistoryPlaybackFilter.ALL, Screen.History().initialFilter)

        for (route in routes) {
            val encoded = json.encodeToString(Screen.serializer(), route)
            val decoded = json.decodeFromString(Screen.serializer(), encoded)
            assertEquals(route, decoded)
        }
    }
}
