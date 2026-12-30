package dev.gyro.core.ui.component.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamThumbnailCacheTest {

    @Test
    fun cacheFileName_isDeterministicAndTrimmed() {
        val url = "https://cdn.example.com/live/cctv1/index.m3u8"
        val padded = "  $url  "

        val first = StreamThumbnailCache.cacheFileName(url)
        val second = StreamThumbnailCache.cacheFileName(padded)

        assertEquals(first, second)
        assertTrue(first.endsWith(".jpg"))
        assertEquals(68, first.length) // 64 hex chars + ".jpg"
    }

    @Test
    fun cacheFileName_differsForDifferentStreams() {
        val a = StreamThumbnailCache.cacheFileName("https://cdn.example.com/a.m3u8")
        val b = StreamThumbnailCache.cacheFileName("https://cdn.example.com/b.m3u8")

        assertNotEquals(a, b)
    }
}
