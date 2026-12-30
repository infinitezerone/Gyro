package dev.gyro.core.data.repository

import dev.gyro.core.database.dao.BrowserHistoryDao
import dev.gyro.core.database.entity.BrowserHistoryEntity
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.testing.time.FakeGyroClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultBrowserHistoryRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun recordVisit_filtersNonHttpBlankAndMalformedUrls() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        val rejected = listOf(
            "",
            "   ",
            "about:blank",
            "javascript:void(0)",
            "file:///sdcard/video.mp4",
            "content://media/external/video/1",
            "data:text/html,<h1>hi</h1>",
            "ftp://example.com/file.mp4",
            "mailto:user@example.com",
            "http://",
            "https:///path-only",
            "not a url",
        )
        for (url in rejected) {
            repo.recordVisit(url, "Ignored")
        }

        assertTrue(repo.observeHistory().first().isEmpty())
    }

    @Test
    fun recordVisit_derivesLowercaseHostTrimmedFieldsAndFallbackTitle() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 10_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        repo.recordVisit("  HTTPS://WWW.Example.COM:8443/watch?v=1  ", "  Sample Video  ")
        clock.advanceBy(5_000L)
        repo.recordVisit("http://Media.LOCAL/index.html", "   ")

        val entries = repo.observeHistory().first()
        assertEquals(
            listOf(
                BrowserHistoryEntry(
                    url = "http://media.local/index.html",
                    title = "media.local",
                    host = "media.local",
                    visitedAtMs = 15_000L,
                ),
                BrowserHistoryEntry(
                    url = "https://www.example.com:8443/watch?v=1",
                    title = "Sample Video",
                    host = "www.example.com",
                    visitedAtMs = 10_000L,
                ),
            ),
            entries,
        )
    }

    @Test
    fun recordVisit_deduplicatesNormalizedUrlsAndPreservesQuery() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        repo.recordVisit("https://Example.COM", "Home")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://example.com/", "Home Slash")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://example.com:443/#section", "Home Fragment")
        clock.advanceBy(1_000L)
        repo.recordVisit("http://plain.example:80/video?token=AbC#t=12", "Query Token")
        clock.advanceBy(1_000L)
        repo.recordVisit("http://plain.example/video?token=XyZ", "Other Token")

        val entries = repo.observeHistory().first()
        assertEquals(
            listOf(
                BrowserHistoryEntry(
                    url = "http://plain.example/video?token=XyZ",
                    title = "Other Token",
                    host = "plain.example",
                    visitedAtMs = 5_000L,
                ),
                BrowserHistoryEntry(
                    url = "http://plain.example/video?token=AbC",
                    title = "Query Token",
                    host = "plain.example",
                    visitedAtMs = 4_000L,
                ),
                BrowserHistoryEntry(
                    url = "https://example.com/",
                    title = "Home Fragment",
                    host = "example.com",
                    visitedAtMs = 3_000L,
                ),
            ),
            entries,
        )

        repo.deleteByUrl("https://EXAMPLE.com:443/#other")
        assertEquals(2, repo.observeHistory().first().size)
    }

    @Test
    fun deleteByUrl_deletesBothNormalizedAndLegacyRawKeys() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        // Legacy row saved before URL normalization added a trailing slash.
        dao.upsert(
            BrowserHistoryEntity(
                url = "https://legacy.example",
                title = "Legacy Home",
                host = "legacy.example",
                visitedAtMs = 1_000L,
            ),
        )
        // Normalized row sharing the same canonical form.
        dao.upsert(
            BrowserHistoryEntity(
                url = "https://legacy.example/",
                title = "Normalized Home",
                host = "legacy.example",
                visitedAtMs = 2_000L,
            ),
        )

        // Deleting by the legacy row's exact raw URL removes both the legacy row and its normalized twin.
        repo.deleteByUrl("https://legacy.example")
        assertTrue(repo.observeHistory().first().isEmpty())
    }

    @Test
    fun recordVisit_upsertsSameUrlAndMovesToTop() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        repo.recordVisit("https://a.example/page", "Page A")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://b.example/page", "Page B")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://a.example/page", "Page A Updated")

        val entries = repo.observeHistory().first()
        assertEquals(2, entries.size)
        assertEquals("https://a.example/page", entries[0].url)
        assertEquals("Page A Updated", entries[0].title)
        assertEquals(3_000L, entries[0].visitedAtMs)
        assertEquals("https://b.example/page", entries[1].url)
    }

    @Test
    fun searchHistory_matchesTitleUrlHostAndEscapesLikeWildcards() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        repo.recordVisit("https://news.example/article", "Kotlin Coroutines")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://docs.example/ratio", "100% Pure Guide")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://video.example/item_1", "Episode One")

        assertEquals(3, repo.searchHistory("   ").first().size)
        assertEquals(
            listOf("https://news.example/article"),
            repo.searchHistory("coroutines").first().map { it.url },
        )
        assertEquals(
            listOf("https://news.example/article"),
            repo.searchHistory("news.example").first().map { it.url },
        )
        assertEquals(
            listOf("https://docs.example/ratio"),
            repo.searchHistory("100%").first().map { it.url },
        )
        assertEquals(
            listOf("https://video.example/item_1"),
            repo.searchHistory("item_1").first().map { it.url },
        )
        assertEquals(listOf("100\\%", "item\\_1"), dao.lastQueries.takeLast(2))
    }

    @Test
    fun deleteByUrlAndClearAll_updateHistory() = runTest(testDispatcher) {
        val dao = FakeBrowserHistoryDao()
        val clock = FakeGyroClock(initialEpochMs = 1_000L)
        val repo = DefaultBrowserHistoryRepository(dao, clock, testDispatcher)

        repo.recordVisit("https://one.example/", "One")
        clock.advanceBy(1_000L)
        repo.recordVisit("https://two.example/", "Two")

        repo.deleteByUrl("   ")
        assertEquals(2, repo.observeHistory().first().size)

        repo.deleteByUrl("  https://one.example/  ")
        assertEquals(
            listOf("https://two.example/"),
            repo.observeHistory().first().map { it.url },
        )

        repo.clearAll()
        assertTrue(repo.observeHistory().first().isEmpty())
    }

    private class FakeBrowserHistoryDao : BrowserHistoryDao {
        private val rows = MutableStateFlow<Map<String, BrowserHistoryEntity>>(emptyMap())
        val lastQueries = mutableListOf<String>()

        override fun observeAll(): Flow<List<BrowserHistoryEntity>> =
            rows.map { map -> map.values.sortedByDescending { it.visitedAtMs } }

        override fun observeRecent(limit: Int): Flow<List<BrowserHistoryEntity>> =
            observeAll().map { list -> list.take(limit) }

        override fun search(query: String): Flow<List<BrowserHistoryEntity>> {
            lastQueries += query
            val literal = unescapeLike(query).lowercase()
            return rows.map { map ->
                map.values
                    .filter { entity ->
                        entity.title.lowercase().contains(literal) ||
                            entity.url.lowercase().contains(literal) ||
                            entity.host.lowercase().contains(literal)
                    }
                    .sortedByDescending { it.visitedAtMs }
            }
        }

        override suspend fun upsert(entry: BrowserHistoryEntity) {
            rows.value = rows.value + (entry.url to entry)
        }

        override suspend fun deleteByUrl(url: String) {
            rows.value = rows.value - url
        }

        override suspend fun clearAll() {
            rows.value = emptyMap()
        }

        private fun unescapeLike(escaped: String): String {
            val sb = StringBuilder(escaped.length)
            var i = 0
            while (i < escaped.length) {
                val c = escaped[i]
                if (c == '\\' && i + 1 < escaped.length) {
                    sb.append(escaped[i + 1])
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}
