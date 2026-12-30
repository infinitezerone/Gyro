package dev.gyro.core.data.repository

import dev.gyro.core.database.dao.BrowserBookmarkDao
import dev.gyro.core.database.entity.BrowserBookmarkEntity
import dev.gyro.core.model.BrowserBookmark
import dev.gyro.core.testing.time.FakeGyroClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultBrowserBookmarkRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun addBookmark_normalizesUrlAndFiltersNonHttp() = runTest(testDispatcher) {
        val dao = FakeBrowserBookmarkDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserBookmarkRepository(dao, clock, testDispatcher)

        repo.addBookmark("", "Empty")
        repo.addBookmark("javascript:alert(1)", "JS")
        repo.addBookmark("file:///sdcard/a.html", "File")
        assertTrue(repo.observeBookmarks().first().isEmpty())

        repo.addBookmark("https://Example.COM:443#top", "   ")
        clock.advanceBy(1_000L)
        repo.addBookmark("http://media.local:80/watch?v=1#t=9", "Watch")

        val bookmarks = repo.observeBookmarks().first()
        assertEquals(
            listOf(
                BrowserBookmark(
                    url = "http://media.local/watch?v=1",
                    title = "Watch",
                    host = "media.local",
                    createdAtMs = 2_000L,
                ),
                BrowserBookmark(
                    url = "https://example.com/",
                    title = "example.com",
                    host = "example.com",
                    createdAtMs = 1_000L,
                ),
            ),
            bookmarks,
        )
        assertTrue(repo.observeIsBookmarked("https://EXAMPLE.com").first())
        assertFalse(repo.observeIsBookmarked("about:blank").first())
    }

    @Test
    fun toggleAndDelete_handleNormalizedAndLegacyRawKeys() = runTest(testDispatcher) {
        val dao = FakeBrowserBookmarkDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserBookmarkRepository(dao, clock, testDispatcher)

        assertTrue(repo.toggleBookmark("https://demo.example:443/page#a", "Demo"))
        assertTrue(repo.observeIsBookmarked("https://demo.example/page").first())

        assertFalse(repo.toggleBookmark("https://DEMO.example/page#b", "Demo"))
        assertTrue(repo.observeBookmarks().first().isEmpty())

        // Legacy row saved without trailing slash.
        dao.upsert(
            BrowserBookmarkEntity(
                url = "https://legacy.example",
                title = "Legacy",
                host = "legacy.example",
                createdAtMs = 1_000L,
            ),
        )
        dao.upsert(
            BrowserBookmarkEntity(
                url = "https://legacy.example/",
                title = "Normalized",
                host = "legacy.example",
                createdAtMs = 2_000L,
            ),
        )
        repo.deleteByUrl("https://legacy.example")
        assertTrue(repo.observeBookmarks().first().isEmpty())
    }

    private class FakeBrowserBookmarkDao : BrowserBookmarkDao {
        private val rows = MutableStateFlow<Map<String, BrowserBookmarkEntity>>(emptyMap())

        override fun observeAll(): Flow<List<BrowserBookmarkEntity>> =
            rows.map { map -> map.values.sortedByDescending { it.createdAtMs } }

        override fun observeIsBookmarked(url: String): Flow<Boolean> =
            rows.map { map -> url in map }

        override suspend fun upsert(entry: BrowserBookmarkEntity) {
            rows.value = rows.value + (entry.url to entry)
        }

        override suspend fun deleteByUrl(url: String) {
            rows.value = rows.value - url
        }
    }
}
