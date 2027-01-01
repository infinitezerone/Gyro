package dev.gyro.core.network

import dev.gyro.core.model.RemoteFileEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteListingCacheTest {

    private var currentTime = 1_000_000L
    private val cache = RemoteListingCache(clock = { currentTime })

    @Test
    fun get_returnsNullWhenEmpty() {
        assertNull(cache.get("src1", "/"))
    }

    @Test
    fun putAndGet_withinTtl_returnsEntries() {
        val entries = listOf(
            RemoteFileEntry(name = "movie.mp4", path = "/movie.mp4", isDirectory = false, sizeBytes = 1024),
        )
        cache.put("src1", "/movies", entries)

        // Different path formats but equivalent: should hit after normalization
        val cached1 = cache.get("src1", "/movies")
        val cached2 = cache.get("src1", "movies/")
        val cached3 = cache.get("src1", "movies")

        assertEquals(entries, cached1)
        assertEquals(entries, cached2)
        assertEquals(entries, cached3)
    }

    @Test
    fun get_expiredTtl_returnsNullAndEvicts() {
        val entries = listOf(RemoteFileEntry(name = "a.mkv", path = "/a.mkv", isDirectory = false))
        cache.put("src1", "/", entries)

        // Still within 5 minutes (4m59s)
        currentTime += 4 * 60 * 1000L + 59_000L
        assertNotNull(cache.get("src1", "/"))

        // Beyond 5 minutes
        currentTime += 2_000L
        assertNull(cache.get("src1", "/"))
    }

    @Test
    fun invalidateSource_onlyEvictsTargetSource() {
        cache.put("src1", "/a", listOf(RemoteFileEntry(name = "1", path = "/a/1", isDirectory = false)))
        cache.put("src1", "/b", listOf(RemoteFileEntry(name = "2", path = "/b/2", isDirectory = false)))
        cache.put("src2", "/a", listOf(RemoteFileEntry(name = "3", path = "/a/3", isDirectory = false)))

        cache.invalidateSource("src1")

        assertNull(cache.get("src1", "/a"))
        assertNull(cache.get("src1", "/b"))
        assertNotNull(cache.get("src2", "/a"))
    }

    @Test
    fun invalidate_singlePath() {
        cache.put("src1", "/a", listOf(RemoteFileEntry(name = "1", path = "/a/1", isDirectory = false)))
        cache.put("src1", "/b", listOf(RemoteFileEntry(name = "2", path = "/b/2", isDirectory = false)))

        cache.invalidate("src1", "/a")

        assertNull(cache.get("src1", "/a"))
        assertNotNull(cache.get("src1", "/b"))
    }

    @Test
    fun lru_evictsOldestWhenCapacityExceeded() {
        // Insert 65 directories in order (DEFAULT_MAX_ENTRIES is 64)
        for (i in 0..64) {
            cache.put("src1", "/dir$i", listOf(RemoteFileEntry(name = "f$i", path = "/dir$i/f$i", isDirectory = false)))
        }

        // The oldest /dir0 should be evicted
        assertNull(cache.get("src1", "/dir0"))
        // The newest /dir64 must still exist
        assertNotNull(cache.get("src1", "/dir64"))
    }
}
