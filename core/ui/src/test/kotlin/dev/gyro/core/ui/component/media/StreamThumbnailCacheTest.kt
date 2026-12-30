package dev.gyro.core.ui.component.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamThumbnailCacheTest {

    @Test
    fun cacheKey_isDeterministicAndStripsQueryAndFragment() {
        val url = "https://cdn.example.com/live/cctv1/index.m3u8"
        val withNoise = "  $url?token=abc#player  "

        val first = StreamThumbnailCache.cacheKey(url)
        val second = StreamThumbnailCache.cacheKey(withNoise)

        assertEquals(first, second)
        assertTrue(first.startsWith("stream_poster_"))
        assertEquals("stream_poster_".length + 64, first.length)
    }

    @Test
    fun cacheKey_differsForDifferentStreamsAndBlankInputIsEmpty() {
        val a = StreamThumbnailCache.cacheKey("https://cdn.example.com/a.m3u8")
        val b = StreamThumbnailCache.cacheKey("https://cdn.example.com/b.m3u8")

        assertNotEquals(a, b)
        assertEquals("", StreamThumbnailCache.cacheKey("   "))
    }
}
