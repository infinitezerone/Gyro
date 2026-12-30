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

    @Test
    fun canonicalKey_normalizesCaseDefaultPortsAndFragmentWhilePreservingQuery() {
        assertEquals(
            "https://cdn.example.com/vod/master.m3u8?token=AbC&exp=123",
            MediaSnifferAccumulator.canonicalKey(
                "HTTPS://CDN.EXAMPLE.COM:443/vod/master.m3u8?token=AbC&exp=123#segment=2",
            ),
        )
        assertEquals(
            "http://cdn.example.com/live/index.m3u8?sig=xyz",
            MediaSnifferAccumulator.canonicalKey(
                "HTTP://CDN.Example.Com:80/live/index.m3u8?sig=xyz#t=10",
            ),
        )
        assertEquals(
            "http://cdn.example.com:8080/live/index.m3u8?sig=xyz",
            MediaSnifferAccumulator.canonicalKey(
                "HTTP://cdn.example.com:8080/live/index.m3u8?sig=xyz#frag",
            ),
        )
        assertEquals(
            "https://cdn.example.com:8443/live/index.m3u8",
            MediaSnifferAccumulator.canonicalKey(
                "https://cdn.example.com:8443/live/index.m3u8",
            ),
        )
        assertEquals(
            "",
            MediaSnifferAccumulator.canonicalKey("   "),
        )
    }

    @Test
    fun deduplicatesDefaultPortAndFragmentButKeepsDistinctQueryTokensSeparate() {
        val acc = MediaSnifferAccumulator()
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://CDN.EXAMPLE.COM:443/vod/master.m3u8?token=aaa#one",
                    pageUrl = "https://site.example.com/watch",
                ),
            ),
        )
        assertFalse(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/master.m3u8?token=aaa#two",
                    pageUrl = "https://site.example.com/watch",
                ),
            ),
        )
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/master.m3u8?token=bbb",
                    pageUrl = "https://site.example.com/watch",
                ),
            ),
        )
        assertEquals(2, acc.snapshot().size)
    }

    @Test
    fun acceptsTextPlainManifestsAndFiltersOtherTextPlain() {
        val page = "https://site.example.com/watch"
        assertEquals(
            SniffedMediaKind.HLS_PLAYLIST,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/index.m3u8", page, mimeType = "text/plain; charset=utf-8"),
            ),
        )
        assertEquals(
            SniffedMediaKind.HLS_PLAYLIST,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/list.m3u", page, mimeType = "text/plain"),
            ),
        )
        assertEquals(
            SniffedMediaKind.DASH_MANIFEST,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/stream.mpd", page, mimeType = "text/plain"),
            ),
        )
        assertNull(
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/video.mp4", page, mimeType = "text/plain"),
            ),
        )
        assertNull(
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/robots.txt", page, mimeType = "text/plain"),
            ),
        )
    }

    @Test
    fun mergesHeadersCaseInsensitivelyAcrossDuplicateIngests() {
        val acc = MediaSnifferAccumulator()
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/index.m3u8",
                pageUrl = "https://site.example.com",
                headers = mapOf("referer" to "https://old.example/", "user-agent" to "UA1"),
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/index.m3u8",
                pageUrl = "https://site.example.com",
                headers = mapOf("Referer" to "https://new.example/", "Cookie" to "sid=9"),
            ),
        )

        val headers = acc.snapshot().single().headers
        assertEquals(3, headers.size)
        assertEquals("https://new.example/", headers["Referer"])
        assertEquals("UA1", headers["user-agent"])
        assertEquals("sid=9", headers["Cookie"])
        assertNull(headers["referer"])
    }

    @Test
    fun assignsSegmentsToLongestMatchingPlaylistPrefix() {
        val acc = MediaSnifferAccumulator()
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/hls/master.m3u8",
                pageUrl = "https://site.example.com/watch",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/hls/video2/index.m3u8",
                pageUrl = "https://site.example.com/watch",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/hls/video2/seg01.ts",
                pageUrl = "https://site.example.com/watch",
                mimeType = "video/mp2t",
            ),
        )
        // Duplicate segment with fragment/default port is ignored.
        assertFalse(
            acc.ingest(
                RawNetworkResource(
                    url = "HTTPS://CDN.EXAMPLE.COM:443/hls/video2/seg01.ts#retry",
                    pageUrl = "https://site.example.com/watch",
                    mimeType = "video/mp2t",
                ),
            ),
        )

        val items = acc.snapshot().associateBy { it.url }
        assertEquals(0, items["https://cdn.example.com/hls/master.m3u8"]?.segmentCount)
        assertEquals(1, items["https://cdn.example.com/hls/video2/index.m3u8"]?.segmentCount)
    }

    @Test
    fun adFilterUsesHostAndPathSegmentBoundaries() {
        val page = "https://site.example.com/watch"
        assertEquals(
            SniffedMediaKind.DIRECT_VIDEO,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/courses/data-analytics-101.mp4", page, contentLengthBytes = 5_000_000L),
            ),
        )
        assertEquals(
            SniffedMediaKind.DIRECT_VIDEO,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/downloads/trailer.mp4", page, contentLengthBytes = 5_000_000L),
            ),
        )
        val blocked = listOf(
            "https://pubads.g.doubleclick.net/gampad/video.mp4",
            "https://analytics.example.com/pixel.mp4",
            "https://cdn.example.com/analytics/event.mp4",
            "https://cdn.example.com/pagead/preroll.mp4",
            "https://cdn.example.com/ads/promo.mp4",
        )
        for (url in blocked) {
            assertNull(
                "Expected ad blocked: $url",
                MediaSnifferAccumulator.classify(RawNetworkResource(url, page, contentLengthBytes = 5_000_000L)),
            )
        }
    }

    @Test
    fun consumePendingSegments_isolatesDeeperSiblingSubdirectory() {
        val acc = MediaSnifferAccumulator()
        // Pending segment sits two levels deep under /vod/ (belongs to video2).
        assertFalse(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/video2/720p/seg01.ts",
                    pageUrl = "https://site.example.com/watch",
                    mimeType = "video/mp2t",
                ),
            ),
        )
        // Parent /vod/master.m3u8 must NOT sweep /vod/video2/720p/.
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/master.m3u8",
                    pageUrl = "https://site.example.com/watch",
                ),
            ),
        )
        // When /vod/video2/master.m3u8 arrives, it cleanly folds its own 720p pending segment.
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://cdn.example.com/vod/video2/master.m3u8",
                    pageUrl = "https://site.example.com/watch",
                ),
            ),
        )

        val items = acc.snapshot().associateBy { it.url }
        assertEquals(0, items["https://cdn.example.com/vod/master.m3u8"]?.segmentCount)
        assertEquals(1, items["https://cdn.example.com/vod/video2/master.m3u8"]?.segmentCount)
    }

    @Test
    fun contentDispositionFilenameClassifiesAndNamesExtensionlessResource() {
        val acc = MediaSnifferAccumulator()
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://api.example.com/download?id=42",
                    pageUrl = "https://site.example.com/watch",
                    mimeType = "application/octet-stream",
                    contentLengthBytes = 5_000_000L,
                    suggestedFileName = "dir/lecture_01.mp4",
                ),
            ),
        )
        assertTrue(
            acc.ingest(
                RawNetworkResource(
                    url = "https://api.example.com/playlist?id=7",
                    pageUrl = "https://site.example.com/watch",
                    mimeType = "text/plain",
                    suggestedFileName = "stream_master.m3u8",
                ),
            ),
        )

        val items = acc.snapshot().associateBy { it.url }
        val video = items["https://api.example.com/download?id=42"]
        assertEquals(SniffedMediaKind.DIRECT_VIDEO, video?.kind)
        assertEquals("lecture_01.mp4", video?.title)

        val hls = items["https://api.example.com/playlist?id=7"]
        assertEquals(SniffedMediaKind.HLS_PLAYLIST, hls?.kind)
        assertEquals("stream_master.m3u8", hls?.title)
    }

    @Test
    fun blobUrlIsIgnoredByAccumulator() {
        val acc = MediaSnifferAccumulator()
        assertFalse(
            acc.ingest(
                RawNetworkResource(
                    url = "blob:https://site.example.com/abc-123",
                    pageUrl = "https://site.example.com/watch",
                ),
            ),
        )
        assertTrue(acc.snapshot().isEmpty())
    }

    @Test
    fun classifiesFmp4HlsMp4SegmentsAsSegmentsWithoutSpammingDirectVideos() {
        val page = "https://site.example.com/watch"
        val segmentUrl =
            "https://media-hls.example.com/b-hls-14/250885278/250885278_480p_h264_7898_ovqopbe71WdPS2UT_1798607919.mp4"
        assertEquals(
            SniffedMediaKind.HLS_SEGMENT,
            MediaSnifferAccumulator.classify(
                RawNetworkResource(segmentUrl, page, mimeType = "video/mp4", contentLengthBytes = 291_000L),
            ),
        )
        assertEquals(
            SniffedMediaKind.HLS_SEGMENT,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/vod/init.mp4", page, mimeType = "video/mp4", contentLengthBytes = 800L),
            ),
        )
        assertEquals(
            SniffedMediaKind.HLS_SEGMENT,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/vod/seg_0012.mp4", page, mimeType = "video/mp4", contentLengthBytes = 420_000L),
            ),
        )
        assertEquals(
            SniffedMediaKind.DIRECT_VIDEO,
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://cdn.example.com/videos/movie_1080p.mp4", page, mimeType = "video/mp4", contentLengthBytes = 5_000_000L),
            ),
        )
    }

    @Test
    fun foldsSmallMp4FilesInSameDirectoryIntoHlsPlaylist() {
        val page = "https://site.example.com/watch"
        val acc = MediaSnifferAccumulator()
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/stream/partA.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 250_000L,
            ),
        )
        assertEquals(1, acc.snapshot().size)

        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/stream/index.m3u8",
                pageUrl = page,
                mimeType = "application/vnd.apple.mpegurl",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/stream/partB.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 260_000L,
            ),
        )
        val snapshot = acc.snapshot()
        assertEquals(1, snapshot.size)
        assertEquals(SniffedMediaKind.HLS_PLAYLIST, snapshot.first().kind)
        assertEquals(2, snapshot.first().segmentCount)
    }

    @Test
    fun ranksLongMainVideoAboveShortAdsAndUnknownAboveShortClips() {
        val page = "https://site.example.com/watch"
        val acc = MediaSnifferAccumulator()
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/ad_preroll.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 8_000_000L,
                durationMs = 5_000L,
                resolutionLabel = "1920x1080",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/unknown_clip.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 1_000_000L,
                durationMs = -1L,
                resolutionLabel = "1280x720",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/main_720p.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 50_000_000L,
                durationMs = 1_200_000L,
                resolutionLabel = "1280x720",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/main_1080p.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 40_000_000L,
                durationMs = 1_200_000L,
                resolutionLabel = "1920x1080",
            ),
        )

        val orderedUrls = acc.snapshot().map { it.url }
        assertEquals(
            listOf(
                "https://cdn.example.com/main_1080p.mp4",
                "https://cdn.example.com/main_720p.mp4",
                "https://cdn.example.com/unknown_clip.mp4",
                "https://cdn.example.com/ad_preroll.mp4",
            ),
            orderedUrls,
        )
    }

    @Test
    fun explicitDashMimeBypassesXmlNoiseExtension() {
        val kind = MediaSnifferAccumulator.classify(
            RawNetworkResource(
                url = "https://cdn.example.com/stream/manifest.xml",
                pageUrl = "https://site.example.com/watch",
                mimeType = "application/dash+xml",
            ),
        )
        assertEquals(SniffedMediaKind.DASH_MANIFEST, kind)
    }

    @Test
    fun probedLongMp4RanksAboveUnprobedHlsAndFiltersBannerAdMp4() {
        val page = "https://site.example.com/watch"
        val acc = MediaSnifferAccumulator()
        acc.ingest(
            RawNetworkResource(
                url = "https://media-hls.example.com/stream.m3u8",
                pageUrl = page,
                mimeType = "application/vnd.apple.mpegurl",
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://ad.example.com/9823-0-300x250.low.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 217_000L,
            ),
        )
        acc.ingest(
            RawNetworkResource(
                url = "https://cdn.example.com/episode_1080p.mp4",
                pageUrl = page,
                mimeType = "video/mp4",
                contentLengthBytes = 187_300_000L,
                durationMs = 989_000L,
                resolutionLabel = "1920x1080",
            ),
        )

        val urls = acc.snapshot().map { it.url }
        assertEquals(
            listOf(
                "https://cdn.example.com/episode_1080p.mp4",
                "https://media-hls.example.com/stream.m3u8",
            ),
            urls,
        )
    }

    @Test
    fun filtersLiveCamAdDomainsAndUserBlockedHosts() {
        val page = "https://site.example.com/watch"
        assertNull(
            MediaSnifferAccumulator.classify(
                RawNetworkResource("https://media-hls.saawsedge.com/live/stream.m3u8", page),
            ),
        )
        assertTrue(MediaSnifferAccumulator.isKnownAdHost("https://edge-hls.saawsedge.com/a/b.m3u8"))
        assertTrue(MediaSnifferAccumulator.isKnownAdHost("saawsedge.com"))
        assertFalse(MediaSnifferAccumulator.isKnownAdHost("https://cdn.example.com/video.mp4"))

        val blocked = setOf("noisy-ads.example")
        assertTrue(MediaSnifferAccumulator.matchesBlockedHost("https://sub.noisy-ads.example/a.m3u8", blocked))
        assertTrue(MediaSnifferAccumulator.matchesBlockedHost("https://noisy-ads.example/a.m3u8", blocked))
        assertFalse(MediaSnifferAccumulator.matchesBlockedHost("https://cdn.example.com/a.m3u8", blocked))
    }
}
