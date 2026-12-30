package dev.gyro.core.data.repository

import dev.gyro.core.model.BrowserSessionSnapshot
import dev.gyro.core.model.BrowserTabSnapshot
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultBrowserSessionStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun saveAndLoad_roundTripsTabsAndNormalizesMissingActiveTab() = runTest(testDispatcher) {
        val file = File(tempFolder.root, "browser_session.json")
        val store = DefaultBrowserSessionStore(file, testDispatcher)

        val snapshot = BrowserSessionSnapshot(
            tabs = listOf(
                BrowserTabSnapshot(
                    id = "tab-1",
                    url = "https://alpha.example/watch?v=1",
                    title = "Alpha",
                    isDesktopMode = true,
                    userAgentPreset = "DESKTOP_CHROME",
                    customUserAgent = "",
                ),
                BrowserTabSnapshot(
                    id = "tab-2",
                    url = "https://beta.example/",
                    title = "Beta",
                    isDesktopMode = false,
                    userAgentPreset = "CUSTOM",
                    customUserAgent = "GyroCustom/1.0",
                ),
            ),
            activeTabId = "tab-2",
        )

        store.saveSession(snapshot)
        assertEquals(snapshot, store.loadSession())

        val staleActive = snapshot.copy(activeTabId = "missing-tab")
        store.saveSession(staleActive)
        assertEquals("tab-1", store.loadSession()?.activeTabId)
    }

    @Test
    fun loadSession_returnsNullForMissingOrCorruptFile() = runTest(testDispatcher) {
        val file = File(tempFolder.root, "browser_session.json")
        val store = DefaultBrowserSessionStore(file, testDispatcher)

        assertNull(store.loadSession())

        file.writeText("{not valid json", Charsets.UTF_8)
        assertNull(store.loadSession())

        file.writeText("""{"tabs":[{"id":{"bad":true}},{"id":"valid-1","url":"https://ok.example/","title":"OK"}]}""")
        val recovered = store.loadSession()
        assertEquals(listOf("valid-1"), recovered?.tabs?.map { it.id })
        assertEquals("valid-1", recovered?.activeTabId)
    }

    @Test
    fun saveEmptyAndClearSession_deleteSessionFile() = runTest(testDispatcher) {
        val file = File(tempFolder.root, "browser_session.json")
        val store = DefaultBrowserSessionStore(file, testDispatcher)

        store.saveSession(
            BrowserSessionSnapshot(
                tabs = listOf(BrowserTabSnapshot(id = "t1", url = "https://a.example/", title = "A")),
                activeTabId = "t1",
            ),
        )
        assertEquals("t1", store.loadSession()?.activeTabId)

        store.saveSession(BrowserSessionSnapshot())
        assertFalse(file.exists())
        assertNull(store.loadSession())

        store.saveSession(
            BrowserSessionSnapshot(
                tabs = listOf(BrowserTabSnapshot(id = "t2", url = "https://b.example/", title = "B")),
                activeTabId = "t2",
            ),
        )
        store.clearSession()
        assertFalse(file.exists())
        assertNull(store.loadSession())
    }

    @Test
    fun concurrentSaveAndClear_leaveNoTempFileAndValidState() = runTest(testDispatcher) {
        val file = File(tempFolder.root, "browser_session.json")
        val tempFile = File(tempFolder.root, "browser_session.json.tmp")
        val store = DefaultBrowserSessionStore(file, testDispatcher)

        coroutineScope {
            repeat(20) { index ->
                launch {
                    store.saveSession(
                        BrowserSessionSnapshot(
                            tabs = listOf(
                                BrowserTabSnapshot(
                                    id = "t-$index",
                                    url = "https://example.test/$index",
                                    title = "Tab $index",
                                ),
                            ),
                            activeTabId = "t-$index",
                        ),
                    )
                }
                if (index % 4 == 0) {
                    launch { store.clearSession() }
                }
            }
        }

        assertFalse(tempFile.exists())
        val loaded = store.loadSession()
        if (loaded != null) {
            assertEquals(1, loaded.tabs.size)
            assertEquals(loaded.tabs.first().id, loaded.activeTabId)
        }
    }
}
