package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSnifferEngineTest {

    @Test
    fun aggregatesHlsSegmentsBeforeAndAfterPlaylistDiscovery() {
        val acc = MediaSnifferAccumulator()

        // Segments arrive before the playlist URL is observed
        assertFalse(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/720p/seg001.ts",
                    pageUrl = "https://site.example.com/watch/1",
                    mimeType = "video/mp2t",
                ),
            ),
        )
        assertFalse(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/720p/seg002.ts",
                    pageUrl = "https://site.example.com/watch/1",
                ),
            ),
        )
        assertTrue(acc.snapshot().isEmpty())

        // Master playlist in parent directory folds pending segments
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/master.m3u8?token=abc",
                    pageUrl = "https://site.example.com/watch/1",
                    pageTitle = "Sample Movie",
                    mimeType = "application/vnd.apple.mpegurl",
                    headers = mapOf("Referer" to "https://site.example.com/watch/1", "Cookie" to "sid=42"),
                ),
            ),
        )

        // New segment increments existing playlist count without adding a segment row
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/720p/seg003.ts",
                    pageUrl = "https://site.example.com/watch/1",
                ),
            ),
        )

        val items = acc.snapshot()
        assertEquals(1, items.size)
        assertEquals(SniffedMediaKind.HLS_PLAYLIST, items[0].kind)
        assertEquals(3, items[0].segmentCount)
        assertEquals("Sample Movie", items[0].title)
        assertEquals("sid=42", items[0].headers["Cookie"])
        assertEquals("https://site.example.com/watch/1", items[0].headers["Referer"])
    }

    @Test
    fun detectsExtensionlessMediaByContentType() {
        val acc = MediaSnifferAccumulator()
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://api.example.com/stream?id=99",
                    pageUrl = "https://site.example.com/video/99",
                    mimeType = "video/mp4; codecs=\"avc1.64001f\"",
                    contentLengthBytes = 12_000_000L,
                    durationMs = 120_000L,
                    resolutionLabel = "1080p",
                ),
            ),
        )

        val item = acc.snapshot().single()
        assertEquals(SniffedMediaKind.DIRECT_VIDEO, item.kind)
        assertEquals("video/mp4", item.mimeType)
        assertEquals(12_000_000L, item.contentLengthBytes)
        assertEquals(120_000L, item.durationMs)
        assertEquals("1080p", item.resolutionLabel)
    }

    @Test
    fun filtersNoiseAdsImagesAudioAndTinyClips() {
        val basePage = "https://site.example.com/watch"
        val noise = listOf(
            RawNetworkResource("blob:https://site.example.com/uuid", basePage),
            RawNetworkResource("data:video/mp4;base64,AAAA", basePage),
            RawNetworkResource("https://cdn.example.com/poster.jpg", basePage, mimeType = "image/jpeg"),
            RawNetworkResource("https://cdn.example.com/app.js", basePage, mimeType = "application/javascript"),
            RawNetworkResource("https://cdn.example.com/track.mp3", basePage, mimeType = "audio/mpeg"),
            RawNetworkResource("https://doubleclick.net/ads/promo.mp4", basePage, contentLengthBytes = 5_000_000L),
            RawNetworkResource("https://cdn.example.com/tiny.mp4", basePage, contentLengthBytes = 10_000L),
        )
        for (resource in noise) {
            assertNull("Expected noise filtered: ${resource.url}", MediaSnifferAccumulator.classify(resource))
        }
    }

    @Test
    fun prioritizesManifestsAndMergesMetadataOnDuplicateUrl() {
        val acc = MediaSnifferAccumulator()
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/video.mp4",
                pageUrl = "https://site.example.com",
                contentLengthBytes = 500_000L,
                headers = mapOf("User-Agent" to "DesktopUA"),
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://CDN.EXAMPLE.COM/video.mp4",
                pageUrl = "https://site.example.com",
                contentLengthBytes = 25_000_000L,
                resolutionLabel = "4K",
                headers = mapOf("Cookie" to "auth=xyz"),
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/index.mpd",
                pageUrl = "https://site.example.com",
                mimeType = "application/dash+xml",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/index.m3u8",
                pageUrl = "https://site.example.com",
            ),
        )

        val items = acc.snapshot()
        assertEquals(3, items.size)
        assertEquals(SniffedMediaKind.HLS_PLAYLIST, items[0].kind)
        assertEquals(SniffedMediaKind.DASH_MANIFEST, items[1].kind)
        assertEquals(SniffedMediaKind.DIRECT_VIDEO, items[2].kind)
        assertEquals(25_000_000L, items[2].contentLengthBytes)
        assertEquals("4K", items[2].resolutionLabel)
        assertEquals(mapOf("User-Agent" to "DesktopUA", "Cookie" to "auth=xyz"), items[2].headers)
    }
}
