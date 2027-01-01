package dev.gyro.core.network

import dev.gyro.core.model.PageRequest
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Default paging behavior contract: SMB / WebDAV enumeration returns everything anyway,
 * so paging is client-side slicing only -- enumerate once on the first call and later pages must hit the cache without re-enumerating.
 */
class RemoteBrowserPagingTest {

    private val source = RemoteSource(
        id = "smb-1",
        type = RemoteSourceType.SMB,
        name = "NAS",
        host = "192.168.1.10",
        port = 445,
    )

    private class SliceBrowser(private val total: Int) : RemoteBrowser {
        var listCalls = 0
        private var cached: List<RemoteFileEntry>? = null

        override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> {
            listCalls++
            return entries(total).also { cached = it }
        }

        override fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? = cached

        override suspend fun testConnection(source: RemoteSource) = Unit

        companion object {
            fun entries(count: Int): List<RemoteFileEntry> = (0 until count).map {
                RemoteFileEntry(
                    name = "f$it.mkv",
                    path = "/f$it.mkv",
                    isDirectory = false,
                    sizeBytes = 1L,
                )
            }
        }
    }

    @Test
    fun firstPageSlicesOneEnumerationAndReportsMore() = runBlocking {
        val browser = SliceBrowser(total = 250)

        val page = browser.listPage(source, "", PageRequest(offset = 0, limit = 100))

        assertEquals(100, page.items.size)
        assertEquals(100, page.nextOffset)
        assertEquals(250, page.totalCount)
        assertEquals(1, browser.listCalls)
    }

    @Test
    fun laterPagesReuseTheCachedListing() = runBlocking {
        val browser = SliceBrowser(total = 250)
        browser.listPage(source, "", PageRequest(offset = 0, limit = 100))

        val second = browser.listPage(source, "", PageRequest(offset = 100, limit = 100))

        assertEquals("f100.mkv", second.items.first().name)
        assertEquals(200, second.nextOffset)
        assertEquals(1, browser.listCalls)
    }

    @Test
    fun lastPageReportsNoNextOffset() = runBlocking {
        val browser = SliceBrowser(total = 250)

        val last = browser.listPage(source, "", PageRequest(offset = 200, limit = 100))

        assertEquals(50, last.items.size)
        assertNull(last.nextOffset)
    }

    @Test
    fun offsetBeyondTheEndReturnsAnEmptyPage() = runBlocking {
        val browser = SliceBrowser(total = 10)

        val page = browser.listPage(source, "", PageRequest(offset = 100, limit = 100))

        assertEquals(0, page.items.size)
        assertNull(page.nextOffset)
    }
}
