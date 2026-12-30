package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpUrlNormalizerTest {

    @Test
    fun isHttpUrl_recognizesHttpAndHttpsCaseInsensitively() {
        assertTrue(HttpUrlNormalizer.isHttpUrl("  HTTP://example.com "))
        assertTrue(HttpUrlNormalizer.isHttpUrl("https://example.com/a"))
        assertFalse(HttpUrlNormalizer.isHttpUrl("ftp://example.com/a"))
        assertFalse(HttpUrlNormalizer.isHttpUrl("about:blank"))
    }

    @Test
    fun normalizeHttpUrlOrNull_normalizesSchemeHostPortsPathFragmentAndPreservesQueryAndUserInfo() {
        val httpsDefault = HttpUrlNormalizer.normalizeHttpUrlOrNull("HTTPS://User:Pass@Example.COM:443#sec")
        assertEquals("https://User:Pass@example.com/", httpsDefault?.url)
        assertEquals("example.com", httpsDefault?.host)

        val httpDefault = HttpUrlNormalizer.normalizeHttpUrlOrNull("http://Example.COM:80/watch?v=1&t=2#top")
        assertEquals("http://example.com/watch?v=1&t=2", httpDefault?.url)
        assertEquals("example.com", httpDefault?.host)

        val customPort = HttpUrlNormalizer.normalizeHttpUrlOrNull("http://127.0.0.1:18080")
        assertEquals("http://127.0.0.1:18080/", customPort?.url)
        assertEquals("127.0.0.1", customPort?.host)

        assertNull(HttpUrlNormalizer.normalizeHttpUrlOrNull("javascript:alert(1)"))
        assertNull(HttpUrlNormalizer.normalizeHttpUrlOrNull("not a url with spaces"))
    }

    @Test
    fun normalizePageUrl_fallsBackSafelyOnMalformedUrls() {
        assertEquals("", HttpUrlNormalizer.normalizePageUrl("   "))
        assertEquals(
            "https://example.com/video?id=1",
            HttpUrlNormalizer.normalizePageUrl("HTTPS://Example.COM:443/video?id=1#frag"),
        )
        assertEquals(
            "http://example.com/path with space",
            HttpUrlNormalizer.normalizePageUrl("  http://example.com/path with space#x "),
        )
    }

    @Test
    fun extractHostAndHostPort_handlePortsAndMalformedUrls() {
        assertEquals("example.com", HttpUrlNormalizer.extractHost("https://Example.COM:8443/a"))
        assertEquals("example.com:8443", HttpUrlNormalizer.extractHostPort("https://Example.COM:8443/a"))
        assertEquals("example.com", HttpUrlNormalizer.extractHostPort("https://Example.COM/a"))
        assertEquals("", HttpUrlNormalizer.extractHost("not valid"))
        assertEquals("", HttpUrlNormalizer.extractHostPort("not valid"))
    }
}
