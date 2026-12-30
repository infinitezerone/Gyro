package dev.gyro.core.ui.component.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BrowserFaviconCacheTest {

    @Test
    fun normalizeHost_lowercasesAndStripsWww() {
        assertEquals("example.com", BrowserFaviconCache.normalizeHost("  WWW.Example.COM "))
        assertEquals("hanime1.me", BrowserFaviconCache.normalizeHost("hanime1.me"))
        assertEquals("", BrowserFaviconCache.normalizeHost("   "))
    }

    @Test
    fun cacheFileName_isStableSha256Png() {
        val a = BrowserFaviconCache.cacheFileName("example.com")
        val b = BrowserFaviconCache.cacheFileName("example.com")
        val c = BrowserFaviconCache.cacheFileName("other.com")
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertEquals(68, a.length)
        assertEquals(".png", a.takeLast(4))
    }
}
