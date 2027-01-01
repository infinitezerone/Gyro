package dev.gyro.feature.browser

import dev.gyro.core.model.RawNetworkResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSnifferLifecycleTest {

    @Test
    fun resetTab_clearsItemsButRemembersNonStandardHeadersForRescan() {
        val sniffer = BrowserSnifferState()
        val tabId = "tab-1"
        sniffer.ensureTab(tabId)

        val videoUrl = "https://cdn.example/ep1/master.m3u8"
        val pageUrl = "https://site.example/watch/ep1"
        sniffer.ingestCandidate(
            tabId,
            RawNetworkResource(
                url = videoUrl,
                pageUrl = pageUrl,
                mimeType = "application/vnd.apple.mpegurl",
                headers = mapOf(
                    "Authorization" to "Bearer token-v1",
                    "X-Sign" to "sig-1",
                    "Cookie" to "sid=old",
                    "Referer" to "https://old.example/",
                    "User-Agent" to "OldUA",
                ),
            ),
        )
        assertEquals(1, sniffer.readSnapshot(tabId).snapshot.size)

        // Navigation/reload clears active sniffed items.
        sniffer.resetTab(tabId, clearTitles = true)
        assertTrue(sniffer.readSnapshot(tabId).snapshot.isEmpty())

        // Rescan emits same URL with fresh Cookie/Referer/UA (no Authorization/X-Sign).
        val rescanned = sniffer.ingestCandidate(
            tabId,
            RawNetworkResource(
                url = videoUrl,
                pageUrl = pageUrl,
                mimeType = "application/vnd.apple.mpegurl",
                headers = mapOf(
                    "Cookie" to "sid=fresh",
                    "Referer" to "https://site.example/",
                    "User-Agent" to "FreshUA",
                ),
            ),
        )
        val headers = rescanned!!.first.snapshot.single().headers
        assertEquals("Bearer token-v1", headers["Authorization"])
        assertEquals("sig-1", headers["X-Sign"])
        assertEquals("sid=fresh", headers["Cookie"])
        assertEquals("https://site.example/", headers["Referer"])
        assertEquals("FreshUA", headers["User-Agent"])
    }

    @Test
    fun ingestCandidate_freshNonStandardHeaderOverridesRememberedValue() {
        val sniffer = BrowserSnifferState()
        val tabId = "tab-1"
        sniffer.ensureTab(tabId)

        val videoUrl = "https://cdn.example/ep1/video.mp4"
        sniffer.ingestCandidate(
            tabId,
            RawNetworkResource(
                url = videoUrl,
                pageUrl = "https://site.example/watch/ep1",
                headers = mapOf("Authorization" to "Bearer old"),
            ),
        )
        sniffer.resetTab(tabId, clearTitles = true)

        val updated = sniffer.ingestCandidate(
            tabId,
            RawNetworkResource(
                url = videoUrl,
                pageUrl = "https://site.example/watch/ep1",
                headers = mapOf("Authorization" to "Bearer new"),
            ),
        )
        assertEquals("Bearer new", updated!!.first.snapshot.single().headers["Authorization"])
        assertNull(updated.first.snapshot.single().headers["Cookie"])
    }
}
