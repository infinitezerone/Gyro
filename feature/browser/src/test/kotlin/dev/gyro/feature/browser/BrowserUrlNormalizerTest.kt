package dev.gyro.feature.browser

import dev.gyro.core.data.remote.StreamMetadataProbe
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.HlsVariant
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.model.SniffedSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserUrlNormalizerTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun normalizeBrowserInput_handlesUrlsDomainsAndSearch() {
        assertEquals("", normalizeBrowserInput("   "))
        assertEquals("https://example.com/v", normalizeBrowserInput("https://example.com/v"))
        assertEquals("http://example.com", normalizeBrowserInput("http://example.com"))
        assertEquals("https://example.com/watch", normalizeBrowserInput("example.com/watch"))
        assertEquals("http://192.168.1.10:8080/live", normalizeBrowserInput("192.168.1.10:8080/live"))
        assertEquals("http://localhost:3000", normalizeBrowserInput("localhost:3000"))
        assertEquals(
            "https://www.bing.com/search?q=gyro+player",
            normalizeBrowserInput("gyro player"),
        )
        assertEquals(
            "https://www.bing.com/search?q=javascript%3Aalert%281%29",
            normalizeBrowserInput("javascript:alert(1)"),
        )
    }

    @Test
    fun formatHelpers_formatSizeAndDuration() {
        assertNull(formatSniffedSize(-1L))
        assertEquals("512 B", formatSniffedSize(512L))
        assertEquals("2 KB", formatSniffedSize(2048L))
        assertEquals("1.5 MB", formatSniffedSize((1.5 * 1024 * 1024).toLong()))
        assertNull(formatSniffedDuration(0L))
        assertEquals("1:05", formatSniffedDuration(65_000L))
        assertEquals("1:01:05", formatSniffedDuration(3_665_000L))
    }

    @Test
    fun parseJsPayload_parsesValidAndRejectsMalformed() {
        val valid = BrowserSnifferBridge.parseJsPayload(
            """{"source":"JS_FETCH","url":"https://cdn.example.com/index.m3u8","mimeType":"application/vnd.apple.mpegurl","contentLengthBytes":1024,"durationSec":12.5,"width":1920,"height":1080,"extra":true}""",
        )
        assertNotNull(valid)
        assertEquals(SniffedSource.JS_FETCH, valid?.source)
        assertEquals("https://cdn.example.com/index.m3u8", valid?.url)
        assertEquals(1024L, valid?.contentLengthBytes)
        assertEquals(12_500L, valid?.durationMs)
        assertEquals("1920x1080", valid?.resolutionLabel)

        assertNull(BrowserSnifferBridge.parseJsPayload("{broken"))
        assertNull(BrowserSnifferBridge.parseJsPayload("""{"url":"javascript:void(0)"}"""))
        assertNull(BrowserSnifferBridge.parseJsPayload("""{"mimeType":"video/mp4"}"""))
    }

    @Test
    fun viewModel_recordsHistoryAndForwardsAntiHotlinkHeadersOnDownload() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val dummyTask = mockk<DownloadTask>(relaxed = true)
        val headers = mapOf(
            "Cookie" to "sid=abc",
            "Referer" to "https://site.example/watch",
            "User-Agent" to BrowserSnifferBridge.DESKTOP_USER_AGENT,
        )

        coEvery {
            downloadRepo.probeHlsUrl("https://cdn.example/master.m3u8", headers)
        } returns HlsProbeResult.ReadySingle(
            playlistUrl = "https://cdn.example/master.m3u8",
            targetUrl = "https://cdn.example/index.m3u8",
            durationSec = 120.0,
            estimatedBytes = 5_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        coEvery {
            downloadRepo.enqueueHlsUrl(
                url = any(),
                variantUrl = any(),
                displayName = any(),
                estimatedBytes = any(),
                headers = any(),
                replaceExisting = any(),
            )
        } returns dummyTask

        val vm = BrowserViewModel(historyRepo, downloadRepo, mockk<StreamUrlProber>(relaxed = true))
        val tabId = vm.createTab("https://site.example/watch")
        assertNotNull(tabId)
        val safeTabId = tabId ?: return@runTest

        vm.onPageCommitted(safeTabId, "https://site.example/watch", "Sample Page")
        vm.onPageCommitted(safeTabId, "https://site.example/watch", "Sample Page")
        advanceUntilIdle()
        coVerify(exactly = 1) {
            historyRepo.recordVisit("https://site.example/watch", "Sample Page")
        }

        vm.onRawMediaCandidate(
            safeTabId,
            RawNetworkResource(
                url = "https://cdn.example/master.m3u8",
                pageUrl = "https://site.example/watch",
                pageTitle = "Sample Video",
                source = SniffedSource.JS_FETCH,
                headers = headers,
                detectedAtMs = 1L,
            ),
        )
        val sniffed = vm.uiState.value.sniffedItems
        assertEquals(1, sniffed.size)
        assertEquals(SniffedMediaKind.HLS_PLAYLIST, sniffed.first().kind)
        assertTrue(vm.uiState.value.tabs.first().sniffedCount == 1)

        vm.downloadSniffedItem(sniffed.first())
        advanceUntilIdle()
        coVerify(exactly = 1) {
            downloadRepo.enqueueHlsUrl(
                url = "https://cdn.example/master.m3u8",
                variantUrl = "https://cdn.example/index.m3u8",
                displayName = "Sample Video",
                estimatedBytes = 5_000_000L,
                headers = headers,
                replaceExisting = false,
            )
        }
    }

    @Test
    fun mergeRequestHeadersCaseInsensitive_deduplicatesAndPrefersOverrides() {
        val merged = mergeRequestHeadersCaseInsensitive(
            existing = mapOf(
                "referer" to "https://old.example/",
                "user-agent" to "OldUA",
                "Accept" to "*/*",
            ),
            overrides = mapOf(
                "Referer" to "https://new.example/",
                "User-Agent" to "NewUA",
                "Cookie" to "sid=1",
            ),
        )
        assertEquals(4, merged.size)
        assertEquals("https://new.example/", merged["Referer"])
        assertEquals("NewUA", merged["User-Agent"])
        assertEquals("sid=1", merged["Cookie"])
        assertEquals("*/*", merged["Accept"])
        assertNull(merged["referer"])
        assertNull(merged["user-agent"])
    }

    @Test
    fun viewModel_preservesFocusedAddressBarBackfillsTitleAndRejectsDashDownload() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = BrowserViewModel(historyRepo, downloadRepo, mockk<StreamUrlProber>(relaxed = true))
        val tabId = vm.createTab("http://127.0.0.1:18080/") ?: error("tab not created")

        vm.setAddressBarFocused(true)
        vm.updateAddressBarText("typing.example")
        vm.onPageStarted(tabId, "http://127.0.0.1:18080/")
        vm.onPageFinished(tabId, "http://127.0.0.1:18080/", "", canGoBack = false, canGoForward = false)
        assertEquals("typing.example", vm.uiState.value.addressBarText)

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "http://127.0.0.1:18080/index.m3u8",
                pageUrl = "http://127.0.0.1:18080/",
                pageTitle = null,
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 1L,
            ),
        )
        assertEquals("127.0.0.1", vm.uiState.value.sniffedItems.first().title)

        vm.onTitleChanged(tabId, "Gyro Sniffer Test Page")
        assertEquals("Gyro Sniffer Test Page", vm.uiState.value.sniffedItems.first().title)

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "http://127.0.0.1:18080/manifest.mpd",
                pageUrl = "http://127.0.0.1:18080/",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 2L,
            ),
        )
        val dashItem = vm.uiState.value.sniffedItems.first { it.kind == SniffedMediaKind.DASH_MANIFEST }
        vm.downloadSniffedItem(dashItem)
        advanceUntilIdle()
        coVerify(exactly = 0) {
            downloadRepo.enqueueUrl(any(), any(), any(), any())
        }
    }

    @Test
    fun normalizePageKey_collapsesTrailingSlashCaseDefaultPortAndFragment() {
        assertEquals(
            "http://127.0.0.1:18080/",
            normalizePageKey("http://127.0.0.1:18080"),
        )
        assertEquals(
            "http://127.0.0.1:18080/",
            normalizePageKey("HTTP://127.0.0.1:18080/#player"),
        )
        assertEquals(
            "https://example.com/watch?v=1",
            normalizePageKey("HTTPS://Example.COM:443/watch?v=1#t=10"),
        )
        assertEquals(
            "http://example.com/",
            normalizePageKey("http://example.com:80"),
        )
    }

    @Test
    fun viewModel_backfillsHlsTitleAcrossSlashPortAndFragmentDifferences() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = BrowserViewModel(historyRepo, downloadRepo, mockk<StreamUrlProber>(relaxed = true))
        val tabId = vm.createTab("http://127.0.0.1:18080") ?: error("tab not created")

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "http://127.0.0.1:18080/stream/index.m3u8",
                pageUrl = "http://127.0.0.1:18080",
                pageTitle = null,
                source = SniffedSource.INTERCEPT_REQUEST,
                detectedAtMs = 1L,
            ),
        )
        assertEquals("127.0.0.1", vm.uiState.value.sniffedItems.first().title)

        // WebView reports normalized URL with trailing slash and fragment, plus temporary host:port title first.
        vm.onPageStarted(tabId, "http://127.0.0.1:18080/")
        vm.onTitleChanged(tabId, "127.0.0.1:18080")
        assertEquals("127.0.0.1", vm.uiState.value.sniffedItems.first().title)

        vm.onPageCommitted(tabId, "http://127.0.0.1:18080/#top", "Gyro Sniffer Test Page")
        assertEquals("Gyro Sniffer Test Page", vm.uiState.value.sniffedItems.first().title)
    }

    @Test
    fun displayDomainAndHttpsHelpers_cleanRawUrls() {
        assertEquals("example.com", formatDisplayDomain("https://www.example.com/watch?v=1"))
        assertEquals("127.0.0.1:18080", formatDisplayDomain("http://127.0.0.1:18080/"))
        assertEquals("", formatDisplayDomain("   "))
        assertTrue(isHttpsUrl("https://example.com"))
        assertTrue(!isHttpsUrl("http://example.com"))
    }

    @Test
    fun viewModel_clearSniffedItemsAndCloseAllTabs() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = BrowserViewModel(historyRepo, downloadRepo, mockk<StreamUrlProber>(relaxed = true))
        val tab1 = vm.createTab("https://site1.example/watch") ?: error("tab1")
        val tab2 = vm.createTab("https://site2.example/watch") ?: error("tab2")

        vm.onRawMediaCandidate(
            tab2,
            RawNetworkResource(
                url = "https://cdn.example/video.mp4",
                pageUrl = "https://site2.example/watch",
                source = SniffedSource.DOM_VIDEO,
                detectedAtMs = 1L,
            ),
        )
        assertEquals(1, vm.uiState.value.sniffedItems.size)
        assertEquals(2, vm.uiState.value.tabs.size)

        vm.clearSniffedItems(tab2)
        assertTrue(vm.uiState.value.sniffedItems.isEmpty())
        assertEquals(0, vm.uiState.value.tabs.first { it.id == tab2 }.sniffedCount)

        vm.closeAllTabs()
        assertEquals(1, vm.uiState.value.tabs.size)
        assertEquals("", vm.uiState.value.currentUrl)
        assertTrue(vm.uiState.value.activeTabId != tab1 && vm.uiState.value.activeTabId != tab2)
    }

    @Test
    fun viewModel_tracksPageErrorAcrossPageFinishedAndClearsOnStartOrHome() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = BrowserViewModel(historyRepo, downloadRepo, mockk<StreamUrlProber>(relaxed = true))
        val tabId = vm.createTab("https://offline.example/") ?: error("tabId")

        vm.onPageError(tabId, "https://offline.example/", "net::ERR_NAME_NOT_RESOLVED")
        assertEquals("net::ERR_NAME_NOT_RESOLVED", vm.uiState.value.errorMessage)
        assertTrue(!vm.uiState.value.isLoading)

        // WebView fires onPageFinished right after onReceivedError; error overlay must stay visible.
        vm.onPageFinished(tabId, "https://offline.example/", "", canGoBack = false, canGoForward = false)
        assertEquals("net::ERR_NAME_NOT_RESOLVED", vm.uiState.value.errorMessage)

        vm.onPageStarted(tabId, "https://offline.example/")
        assertNull(vm.uiState.value.errorMessage)

        vm.onPageError(tabId, "https://offline.example/", "net::ERR_TIMED_OUT")
        assertEquals("net::ERR_TIMED_OUT", vm.uiState.value.errorMessage)

        vm.navigateHome(tabId)
        assertNull(vm.uiState.value.errorMessage)
        assertEquals("", vm.uiState.value.currentUrl)
        assertEquals("", vm.uiState.value.currentTitle)
    }

    @Test
    fun viewModel_capsRecentVisitsAtEight() = runTest(testDispatcher) {
        val entries = (1..12).map { i ->
            BrowserHistoryEntry(
                url = "https://site$i.example/",
                title = "Site $i",
                host = "site$i.example",
                visitedAtMs = i.toLong(),
            )
        }
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        every { historyRepo.observeHistory() } returns flowOf(entries)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = BrowserViewModel(historyRepo, downloadRepo, mockk<StreamUrlProber>(relaxed = true))

        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.recentVisits.collect {}
        }
        advanceUntilIdle()
        assertEquals(8, vm.recentVisits.value.size)
        assertEquals("https://site1.example/", vm.recentVisits.value.first().url)
        assertEquals("https://site8.example/", vm.recentVisits.value.last().url)
        job.cancel()
    }

    @Test
    fun viewModel_proactivelyProbesHlsMasterCachesVariantsAndEnqueuesSelectedQuality() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val dummyTask = mockk<DownloadTask>(relaxed = true)
        val headers = mapOf("Referer" to "https://site.example/watch", "Cookie" to "k=v")
        val v1080 = HlsResolvedVariant(
            variant = HlsVariant(
                url = "https://cdn.example/1080p.m3u8",
                bandwidth = 5_000_000L,
                width = 1920,
                height = 1080,
                codecs = "avc1.640028",
            ),
            durationSec = 120.0,
            estimatedBytes = 75_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        val v720 = HlsResolvedVariant(
            variant = HlsVariant(
                url = "https://cdn.example/720p.m3u8",
                bandwidth = 2_500_000L,
                width = 1280,
                height = 720,
                codecs = "avc1.4d001f",
            ),
            durationSec = 120.0,
            estimatedBytes = 37_500_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        coEvery {
            downloadRepo.probeHlsUrl("https://cdn.example/master.m3u8", headers)
        } returns HlsProbeResult.ReadyMaster("https://cdn.example/master.m3u8", listOf(v1080, v720))
        coEvery {
            downloadRepo.enqueueHlsUrl(any(), any(), any(), any(), any(), any())
        } returns dummyTask

        val vm = BrowserViewModel(historyRepo, downloadRepo, prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/master.m3u8",
                pageUrl = "https://site.example/watch",
                pageTitle = "Concert",
                source = SniffedSource.JS_FETCH,
                headers = headers,
                detectedAtMs = 1L,
            ),
        )
        advanceUntilIdle()

        val enriched = vm.uiState.value.sniffedItems.first()
        assertEquals("1920x1080", enriched.resolutionLabel)
        assertEquals(120_000L, enriched.durationMs)
        assertEquals(75_000_000L, enriched.contentLengthBytes)
        assertEquals(2, vm.uiState.value.hlsVariantCounts["https://cdn.example/master.m3u8"])

        // Clicking download opens quality picker instantly from cache (no second probe call).
        vm.downloadSniffedItem(enriched)
        advanceUntilIdle()
        val picker = vm.uiState.value.hlsPicker
        assertTrue(picker is BrowserHlsPickerState.Ready)
        assertEquals(2, (picker as BrowserHlsPickerState.Ready).variants.size)
        coVerify(exactly = 1) { downloadRepo.probeHlsUrl("https://cdn.example/master.m3u8", headers) }

        vm.selectHlsVariant(v720)
        advanceUntilIdle()
        assertNull(vm.uiState.value.hlsPicker)
        coVerify(exactly = 1) {
            downloadRepo.enqueueHlsUrl(
                url = "https://cdn.example/master.m3u8",
                variantUrl = "https://cdn.example/720p.m3u8",
                displayName = "Concert",
                estimatedBytes = 37_500_000L,
                headers = headers,
                replaceExisting = false,
            )
        }
    }

    @Test
    fun viewModel_proactivelyEnrichesDirectVideoMetadata() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        coEvery {
            prober.probeMetadata("https://cdn.example/clip.mp4", any())
        } returns StreamMetadataProbe(contentType = "video/mp4", contentLengthBytes = 12_345_678L)

        val vm = BrowserViewModel(historyRepo, downloadRepo, prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/clip.mp4",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.INTERCEPT_REQUEST,
                detectedAtMs = 1L,
            ),
        )
        advanceUntilIdle()

        val item = vm.uiState.value.sniffedItems.first()
        assertEquals("video/mp4", item.mimeType)
        assertEquals(12_345_678L, item.contentLengthBytes)
    }
}
