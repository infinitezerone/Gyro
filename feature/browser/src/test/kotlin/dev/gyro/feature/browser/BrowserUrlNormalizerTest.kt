package dev.gyro.feature.browser

import dev.gyro.core.data.remote.StreamMetadataProbe
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.BrowserBookmarkRepository
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.BrowserSessionStore
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.BrowserBookmark
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.BrowserSessionSnapshot
import dev.gyro.core.model.BrowserTabSnapshot
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.HlsVariant
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.model.SniffedSource
import dev.gyro.core.model.UserSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun defaultMockSettingsRepository(
        settings: UserSettings = UserSettings(),
    ): SettingsRepository = mockk<SettingsRepository>(relaxed = true).apply {
        every { currentSettings } returns settings
        every { this@apply.settings } returns flowOf(settings)
    }

    private fun createViewModel(
        historyRepo: BrowserHistoryRepository = mockk(relaxed = true),
        bookmarkRepo: BrowserBookmarkRepository = mockk(relaxed = true),
        sessionStore: BrowserSessionStore = mockk(relaxed = true),
        settingsRepository: SettingsRepository = defaultMockSettingsRepository(),
        downloadRepo: DownloadRepository = mockk(relaxed = true),
        prober: StreamUrlProber = mockk(relaxed = true),
    ) = BrowserViewModel(historyRepo, bookmarkRepo, sessionStore, settingsRepository, downloadRepo, prober)

    @Test
    fun normalizeBrowserInput_handlesUrlsDomainsAndSearch() {
        assertEquals("", normalizeBrowserInput("   "))
        assertEquals("https://example.com/v", normalizeBrowserInput("https://example.com/v"))
        assertEquals("http://example.com", normalizeBrowserInput("http://example.com"))
        assertEquals("https://example.com/watch", normalizeBrowserInput("example.com/watch"))
        assertEquals("http://192.168.1.10:8080/live", normalizeBrowserInput("192.168.1.10:8080/live"))
        assertEquals("http://localhost:3000", normalizeBrowserInput("localhost:3000"))
        assertEquals(
            "https://www.google.com/search?q=gyro+player",
            normalizeBrowserInput("gyro player"),
        )
        assertEquals(
            "https://www.google.com/search?q=javascript%3Aalert%281%29",
            normalizeBrowserInput("javascript:alert(1)"),
        )
        assertEquals(BrowserSearchEngine.YANDEX, BrowserSearchEngine.fromKey("yandex"))
        assertEquals(
            "https://yandex.com/search/?text=gyro+player",
            normalizeBrowserInput("gyro player", BrowserSearchEngine.YANDEX),
        )
    }

    @Test
    fun extractClipboardUrl_acceptsUrlsOnlyAndRejectsPlainText() {
        assertEquals(
            "https://example.com/watch?v=1",
            extractClipboardUrl("  https://example.com/watch?v=1  "),
        )
        assertEquals("http://foo.bar", extractClipboardUrl("http://foo.bar"))
        assertEquals("hanime1.me/watch", extractClipboardUrl("hanime1.me/watch"))
        assertEquals("192.168.1.2:8080/live", extractClipboardUrl("192.168.1.2:8080/live"))
        assertEquals("localhost:3000", extractClipboardUrl("localhost:3000"))

        assertNull(extractClipboardUrl(null))
        assertNull(extractClipboardUrl("   "))
        assertNull(extractClipboardUrl("hello world"))
        assertNull(extractClipboardUrl("今天天气不错"))
        assertNull(extractClipboardUrl("3.14"))
        assertNull(extractClipboardUrl("v1.2.3"))
        assertNull(extractClipboardUrl("user@example.com"))
        assertNull(extractClipboardUrl("mailto:a@b.com"))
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

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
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
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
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
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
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
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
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
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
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
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)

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

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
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

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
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

    @Test
    fun viewModel_collapsesHlsChildVariantsWhenChildArrivesBeforeAndAfterMaster() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val v1080 = HlsResolvedVariant(
            variant = HlsVariant(
                url = "https://cdn.example/1080p.m3u8?t=1",
                bandwidth = 5_000_000L,
                width = 1920,
                height = 1080,
                codecs = "avc1.640028",
            ),
            durationSec = 100.0,
            estimatedBytes = 50_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        val v720 = HlsResolvedVariant(
            variant = HlsVariant(
                url = "https://cdn.example/720p.m3u8?t=1",
                bandwidth = 2_500_000L,
                width = 1280,
                height = 720,
                codecs = "avc1.4d001f",
            ),
            durationSec = 100.0,
            estimatedBytes = 25_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        coEvery {
            downloadRepo.probeHlsUrl("https://cdn.example/1080p.m3u8?t=1", any())
        } returns HlsProbeResult.ReadySingle(
            playlistUrl = "https://cdn.example/1080p.m3u8?t=1",
            targetUrl = "https://cdn.example/1080p.m3u8?t=1",
            durationSec = 100.0,
            estimatedBytes = 50_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        coEvery {
            downloadRepo.probeHlsUrl("https://cdn.example/master.m3u8?t=1", any())
        } returns HlsProbeResult.ReadyMaster("https://cdn.example/master.m3u8?t=1", listOf(v1080, v720))

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        // Child 1080p arrives BEFORE master.
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/1080p.m3u8?t=1",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 1L,
            ),
        )
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.sniffedItems.size)
        assertEquals(1, vm.uiState.value.tabs.first { it.id == tabId }.sniffedCount)

        // Master arrives and collapses the earlier 1080p child variant.
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/master.m3u8?t=1",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 2L,
            ),
        )
        advanceUntilIdle()
        assertEquals(listOf("https://cdn.example/master.m3u8?t=1"), vm.uiState.value.sniffedItems.map { it.url })
        assertEquals(1, vm.uiState.value.tabs.first { it.id == tabId }.sniffedCount)
        assertEquals(2, vm.uiState.value.hlsVariantCounts["https://cdn.example/master.m3u8?t=1"])

        // Child 720p arrives AFTER master (with uppercase host, default port, and fragment) and stays hidden + unprobed.
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "HTTPS://CDN.EXAMPLE:443/720p.m3u8?t=1#frag",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 3L,
            ),
        )
        advanceUntilIdle()
        assertEquals(listOf("https://cdn.example/master.m3u8?t=1"), vm.uiState.value.sniffedItems.map { it.url })
        assertEquals(1, vm.uiState.value.tabs.first { it.id == tabId }.sniffedCount)
        coVerify(exactly = 0) {
            downloadRepo.probeHlsUrl(match { it.contains("720p.m3u8") }, any())
        }

        // Clearing resets suppressed children so a fresh 720p stream on a new load is visible again.
        vm.clearSniffedItems(tabId)
        assertEquals(0, vm.uiState.value.sniffedItems.size)
        assertEquals(0, vm.uiState.value.tabs.first { it.id == tabId }.sniffedCount)
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/720p.m3u8?t=1",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 4L,
            ),
        )
        assertEquals(1, vm.uiState.value.sniffedItems.size)
        assertEquals(1, vm.uiState.value.tabs.first { it.id == tabId }.sniffedCount)
    }

    @Test
    fun viewModel_collapsesReadySingleRedirectTargetAndSyncsTabCount() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        coEvery {
            downloadRepo.probeHlsUrl("https://cdn.example/final.m3u8", any())
        } returns HlsProbeResult.ReadySingle(
            playlistUrl = "https://cdn.example/final.m3u8",
            targetUrl = "https://cdn.example/final.m3u8",
            durationSec = 60.0,
            estimatedBytes = 10_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        coEvery {
            downloadRepo.probeHlsUrl("https://cdn.example/redirect.m3u8", any())
        } returns HlsProbeResult.ReadySingle(
            playlistUrl = "https://cdn.example/redirect.m3u8",
            targetUrl = "https://CDN.EXAMPLE:443/final.m3u8#play",
            durationSec = 60.0,
            estimatedBytes = 10_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/final.m3u8",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 1L,
            ),
        )
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/redirect.m3u8",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                detectedAtMs = 2L,
            ),
        )
        advanceUntilIdle()

        assertEquals(listOf("https://cdn.example/redirect.m3u8"), vm.uiState.value.sniffedItems.map { it.url })
        assertEquals(1, vm.uiState.value.tabs.first { it.id == tabId }.sniffedCount)
    }

    @Test
    fun viewModel_ignoresAboutBlankInNavigationAndTitleCallbacks() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        vm.navigateHome(tabId)
        assertEquals("", vm.uiState.value.currentUrl)
        assertEquals("", vm.uiState.value.currentTitle)

        vm.onPageStarted(tabId, "about:blank")
        vm.onTitleChanged(tabId, "ABOUT:BLANK")
        vm.onPageFinished(tabId, "  About:Blank  ", "about:blank", canGoBack = false, canGoForward = false)

        assertEquals("", vm.uiState.value.currentUrl)
        assertEquals("", vm.uiState.value.currentTitle)
        assertEquals("", vm.uiState.value.addressBarText)
        assertTrue(!vm.uiState.value.isLoading)
    }

    @Test
    fun isBlankUrl_matchesEmptyAndAboutVariants() {
        assertTrue(isBlankUrl(""))
        assertTrue(isBlankUrl("   "))
        assertTrue(isBlankUrl("about:blank"))
        assertTrue(isBlankUrl("ABOUT:BLANK#section"))
        assertTrue(isBlankUrl("about:blank?foo=1"))
        assertTrue(isBlankUrl("about:srcdoc"))
        assertFalse(isBlankUrl("https://example.com/about:blank"))
    }

    @Test
    fun viewModel_ignoresStalePageCallbacksAfterNavigatingHome() = runTest(testDispatcher) {
        val vm = createViewModel()
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        vm.navigateHome(tabId)
        assertEquals("", vm.uiState.value.currentUrl)

        vm.onPageStarted(tabId, "https://site.example/watch")
        vm.onPageFinished(tabId, "https://site.example/watch", "Old Title", canGoBack = true, canGoForward = false)
        vm.onPageError(tabId, "https://site.example/watch", "net::ERR_ABORTED")
        vm.onSpaRouteChanged(tabId, "https://site.example/next")

        assertEquals("", vm.uiState.value.currentUrl)
        assertEquals("", vm.uiState.value.currentTitle)
        assertNull(vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.canGoBack)
    }

    @Test
    fun viewModel_updatesHistoryStateFromDoUpdateVisitedHistory() = runTest(testDispatcher) {
        val vm = createViewModel()
        val tabId = vm.createTab("https://site.example/start") ?: error("tabId")

        vm.onHistoryUpdated(tabId, "https://site.example/episode/2", canGoBack = true, canGoForward = false)
        assertEquals("https://site.example/episode/2", vm.uiState.value.currentUrl)
        assertTrue(vm.uiState.value.canGoBack)
        assertFalse(vm.uiState.value.canGoForward)

        vm.navigateHome(tabId)
        assertTrue(vm.uiState.value.isStartPage)
        vm.onHistoryUpdated(tabId, "https://site.example/episode/3", canGoBack = true, canGoForward = false)
        assertTrue(vm.uiState.value.isStartPage)
        assertFalse(vm.uiState.value.canGoBack)
    }

    @Test
    fun viewModel_handlesRenderCrashAndDirectDownloadEvents() = runTest(testDispatcher) {
        val vm = createViewModel()
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")
        val events = mutableListOf<BrowserUiEvent>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        vm.onRenderProcessGone(tabId, "https://site.example/watch", "renderer crashed")
        assertEquals("https://site.example/watch", vm.uiState.value.currentUrl)
        assertEquals("renderer crashed", vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.canGoBack)

        vm.onDirectDownload(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/direct.mp4",
                pageUrl = "https://site.example/watch",
                source = SniffedSource.INTERCEPT_REQUEST,
                detectedAtMs = 10L,
            ),
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.sniffedItems.any { it.url == "https://cdn.example/direct.mp4" })
        assertTrue(events.contains(BrowserUiEvent.DirectDownloadCaptured))
        job.cancel()
    }

    @Test
    fun viewModel_retriesProactiveProbeOnceWhenLaterCandidateAddsAuthHeaders() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val url = "https://cdn.example/protected.m3u8"
        val authHeaders = mapOf("Cookie" to "sid=secret", "Referer" to "https://site.example/watch")

        coEvery { downloadRepo.probeHlsUrl(url, emptyMap()) } returns HlsProbeResult.Failed("403")

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = url,
                pageUrl = "https://site.example/watch",
                source = SniffedSource.INTERCEPT_REQUEST,
                headers = emptyMap(),
                detectedAtMs = 1L,
            ),
        )
        advanceUntilIdle()
        coVerify(exactly = 1) { downloadRepo.probeHlsUrl(url, emptyMap()) }

        // Adding only User-Agent (still no Cookie/Referer) must NOT trigger a retry.
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = url,
                pageUrl = "https://site.example/watch",
                source = SniffedSource.INTERCEPT_REQUEST,
                headers = mapOf("User-Agent" to "TestUA"),
                detectedAtMs = 2L,
            ),
        )
        advanceUntilIdle()
        coVerify(exactly = 0) { downloadRepo.probeHlsUrl(url, mapOf("User-Agent" to "TestUA")) }

        // Adding Cookie + Referer triggers the single retry and succeeds!
        val mergedHeaders = authHeaders + ("User-Agent" to "TestUA")
        coEvery { downloadRepo.probeHlsUrl(url, mergedHeaders) } returns HlsProbeResult.ReadySingle(
            playlistUrl = url,
            targetUrl = url,
            durationSec = 90.0,
            estimatedBytes = 20_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = url,
                pageUrl = "https://site.example/watch",
                source = SniffedSource.JS_FETCH,
                headers = authHeaders,
                detectedAtMs = 3L,
            ),
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { downloadRepo.probeHlsUrl(url, mergedHeaders) }
        assertEquals(20_000_000L, vm.uiState.value.sniffedItems.first().contentLengthBytes)
        assertEquals(90_000L, vm.uiState.value.sniffedItems.first().durationMs)
    }

    @Test
    fun viewModel_capsRetryAtOneEvenIfAuthRetryFails() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val url = "https://cdn.example/broken.m3u8"
        coEvery { downloadRepo.probeHlsUrl(url, any()) } returns HlsProbeResult.Failed("500")

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(url = url, pageUrl = "https://site.example/watch", headers = emptyMap(), detectedAtMs = 1L),
        )
        advanceUntilIdle()
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = url,
                pageUrl = "https://site.example/watch",
                headers = mapOf("Referer" to "https://site.example/watch"),
                detectedAtMs = 2L,
            ),
        )
        advanceUntilIdle()
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = url,
                pageUrl = "https://site.example/watch",
                headers = mapOf("Cookie" to "sid=2"),
                detectedAtMs = 3L,
            ),
        )
        advanceUntilIdle()

        coVerify(exactly = 2) { downloadRepo.probeHlsUrl(url, any()) }
    }

    @Test
    fun viewModel_capsConcurrentProactiveProbesAtThree() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()

        coEvery { downloadRepo.probeHlsUrl(any(), any()) } coAnswers {
            val active = inFlight.incrementAndGet()
            peakInFlight.updateAndGet { prev -> maxOf(prev, active) }
            try {
                gate.await()
                HlsProbeResult.Failed("done")
            } finally {
                inFlight.decrementAndGet()
            }
        }

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")

        repeat(6) { idx ->
            vm.onRawMediaCandidate(
                tabId,
                RawNetworkResource(
                    url = "https://cdn.example/stream$idx.m3u8",
                    pageUrl = "https://site.example/watch",
                    source = SniffedSource.JS_FETCH,
                    detectedAtMs = idx.toLong(),
                ),
            )
        }
        runCurrent()
        assertEquals(3, peakInFlight.get())
        assertEquals(3, inFlight.get())

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, peakInFlight.get())
        assertEquals(0, inFlight.get())
        coVerify(exactly = 6) { downloadRepo.probeHlsUrl(any(), any()) }
    }

    @Test
    fun shouldAttachCookiesForOrigin_enforcesSameSiteBoundary() {
        assertTrue(
            BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://cdn.example.com/master.m3u8",
                sourceOrigin = "https://www.example.com",
            ),
        )
        assertTrue(
            BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://video.example.co.uk/stream.m3u8",
                sourceOrigin = "https://player.example.co.uk",
            ),
        )
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://other.co.uk/stream.m3u8",
                sourceOrigin = "https://player.example.co.uk",
            ),
        )
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://bank.example.com/api.m3u8",
                sourceOrigin = "https://evil-tracker.net",
            ),
        )
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://cdn.example.com/master.m3u8",
                sourceOrigin = "",
            ),
        )
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://cdn.example.com/master.m3u8",
                sourceOrigin = "null",
            ),
        )
        // Shared multi-tenant hosts allow exact host match only.
        assertTrue(
            BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://my-site.github.io/video.m3u8",
                sourceOrigin = "https://my-site.github.io",
            ),
        )
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://victim.github.io/video.m3u8",
                sourceOrigin = "https://evil.github.io",
            ),
        )
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://other.cloudfront.net/video.m3u8",
                sourceOrigin = "https://attacker.cloudfront.net",
            ),
        )
        // Newly added ccSLDs stay isolated.
        assertTrue(
            !BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://victim.co.nz/video.m3u8",
                sourceOrigin = "https://evil.co.nz",
            ),
        )
        assertTrue(
            BrowserSnifferBridge.shouldAttachCookiesForOrigin(
                targetUrl = "https://cdn.site.co.nz/video.m3u8",
                sourceOrigin = "https://www.site.co.nz",
            ),
        )
    }

    @Test
    fun captureAntiHotlinkHeaders_doesNotLeakTopPageRefererForNullOriginIframe() {
        val headers = BrowserSnifferBridge.captureAntiHotlinkHeaders(
            url = "https://cdn.example/video.m3u8",
            pageUrl = "https://private.example/secret-page",
            userAgent = "TestUA",
            sourceOrigin = "null",
            isMainFrame = false,
        )
        assertNull(headers["Referer"])
        assertNull(headers["Cookie"])
        assertEquals("TestUA", headers["User-Agent"])

        val validIframeHeaders = BrowserSnifferBridge.captureAntiHotlinkHeaders(
            url = "https://cdn.example/video.m3u8",
            pageUrl = "https://top.example/watch",
            userAgent = "TestUA",
            sourceOrigin = "https://player.embed.example/",
            isMainFrame = false,
        )
        assertEquals("https://player.embed.example", validIframeHeaders["Referer"])
    }

    @Test
    fun mergeRequestHeaders_fillMissingPreservesRealIframeHeaders() {
        val antiHotlink = mapOf(
            "Cookie" to "sid=abc",
            "Referer" to "https://top-page.example/",
            "User-Agent" to "DefaultUA",
        )
        val requestHeaders = mapOf(
            "referer" to "https://iframe-player.example/embed",
            "Origin" to "https://iframe-player.example",
            "User-Agent" to "IframeUA",
        )
        val merged = mergeRequestHeadersCaseInsensitive(
            existing = antiHotlink,
            overrides = requestHeaders,
        )
        assertEquals("sid=abc", merged["Cookie"])
        assertEquals("https://iframe-player.example/embed", merged["referer"])
        assertEquals("https://iframe-player.example", merged["Origin"])
        assertEquals("IframeUA", merged["User-Agent"])
        assertNull(merged["Referer"])
    }

    @Test
    fun viewModel_cancelsInFlightHlsPickerOnSelectTabAndPageChange() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val gate = CompletableDeferred<HlsProbeResult>()
        val url = "https://cdn.example/slow-master.m3u8"
        coEvery { downloadRepo.probeHlsUrl(url, any()) } coAnswers { gate.await() }

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tab1 = vm.createTab("https://site1.example/watch") ?: error("tab1")
        val tab2 = vm.createTab("https://site2.example/watch") ?: error("tab2")

        vm.onRawMediaCandidate(
            tab2,
            RawNetworkResource(url = url, pageUrl = "https://site2.example/watch", detectedAtMs = 1L),
        )
        val item = vm.uiState.value.sniffedItems.single()

        // Start manual HLS picker probe on tab2, then switch to tab1 -> must cancel picker job.
        vm.downloadSniffedItem(item)
        assertTrue(vm.uiState.value.hlsPicker is BrowserHlsPickerState.Probing)
        vm.selectTab(tab1)
        assertNull(vm.uiState.value.hlsPicker)

        // Switching back and starting picker, then navigating away -> must cancel picker job too.
        vm.selectTab(tab2)
        vm.onPageCommitted(tab2, "https://site2.example/watch", "Watch")
        vm.downloadSniffedItem(item)
        assertTrue(vm.uiState.value.hlsPicker is BrowserHlsPickerState.Probing)
        vm.onPageStarted(tab2, "https://site2.example/other")
        assertNull(vm.uiState.value.hlsPicker)

        gate.complete(
            HlsProbeResult.ReadyMaster(
                playlistUrl = url,
                variants = listOf(
                    HlsResolvedVariant(
                        variant = HlsVariant(url = "https://cdn.example/v1.m3u8", bandwidth = 1_000L, width = 1280, height = 720, codecs = null),
                        durationSec = 10.0,
                        estimatedBytes = 1_000L,
                        hasFmp4 = false,
                        hasSeparateTracks = false,
                    ),
                    HlsResolvedVariant(
                        variant = HlsVariant(url = "https://cdn.example/v2.m3u8", bandwidth = 2_000L, width = 1920, height = 1080, codecs = null),
                        durationSec = 10.0,
                        estimatedBytes = 2_000L,
                        hasFmp4 = false,
                        hasSeparateTracks = false,
                    ),
                ),
            ),
        )
        advanceUntilIdle()
        assertNull(vm.uiState.value.hlsPicker)
    }

    @Test
    fun contentDispositionAndAcceptFallback_parseCorrectly() {
        assertEquals(
            "My Video+HD.mp4",
            BrowserSnifferBridge.parseContentDispositionFilename(
                """attachment; filename="fallback.mp4"; filename*=UTF-8''My%20Video+HD.mp4""",
            ),
        )
        assertEquals(
            "clip.m3u8",
            BrowserSnifferBridge.parseContentDispositionFilename("""inline; filename="../sub/clip.m3u8""""),
        )
        assertEquals(
            "bad.mp4",
            BrowserSnifferBridge.parseContentDispositionFilename("attachment; filename=\"bad\r\n\u0000.mp4\""),
        )
        assertNull(BrowserSnifferBridge.parseContentDispositionFilename("""attachment; filename="..""""))
        assertNull(BrowserSnifferBridge.parseContentDispositionFilename("""attachment; filename=".""""))
        assertNull(BrowserSnifferBridge.parseContentDispositionFilename("inline"))

        assertEquals(
            "application/vnd.apple.mpegurl",
            BrowserSnifferBridge.extractAcceptFallbackMime("application/vnd.apple.mpegurl, */*;q=0.1"),
        )
        assertEquals(
            "application/dash+xml",
            BrowserSnifferBridge.extractAcceptFallbackMime("application/dash+xml"),
        )
        assertNull(BrowserSnifferBridge.extractAcceptFallbackMime("text/html,application/xhtml+xml"))

        val blob = BrowserSnifferBridge.parseJsPayload("""{"source":"DOM_BLOB","url":"blob:https://site.example/uuid"}""")
        assertNotNull(blob)
        assertTrue(blob?.isBlobHint == true)

        val withDisp = BrowserSnifferBridge.parseJsPayload(
            """{"source":"JS_FETCH","url":"https://api.example/dl?id=1","contentDisposition":"attachment; filename=\"ep01.mp4\""}""",
        )
        assertEquals("ep01.mp4", withDisp?.suggestedFileName)
    }

    @Test
    fun userAgentPresetResolution_handlesAllPresets() {
        val defaultUa = "MobileDefaultUA"
        assertEquals(defaultUa, BrowserSnifferBridge.resolveUserAgent(BrowserUserAgentPreset.DEFAULT, "", defaultUa))
        assertEquals(
            BrowserSnifferBridge.DESKTOP_USER_AGENT,
            BrowserSnifferBridge.resolveUserAgent(BrowserUserAgentPreset.DESKTOP_CHROME, "", defaultUa),
        )
        assertEquals(
            BrowserSnifferBridge.DESKTOP_SAFARI_USER_AGENT,
            BrowserSnifferBridge.resolveUserAgent(BrowserUserAgentPreset.DESKTOP_SAFARI, "", defaultUa),
        )
        assertEquals(
            BrowserSnifferBridge.IPAD_USER_AGENT,
            BrowserSnifferBridge.resolveUserAgent(BrowserUserAgentPreset.IPAD, "", defaultUa),
        )
        assertEquals(
            "MyCustomBrowser/1.0",
            BrowserSnifferBridge.resolveUserAgent(BrowserUserAgentPreset.CUSTOM, "  MyCustomBrowser/1.0  ", defaultUa),
        )
        assertEquals(
            defaultUa,
            BrowserSnifferBridge.resolveUserAgent(BrowserUserAgentPreset.CUSTOM, "   ", defaultUa),
        )
    }

    @Test
    fun viewModel_tracksBlobVideoFindStateAndUserAgentPresetsPerTab() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo)
        val tab1 = vm.createTab("https://site1.example/watch") ?: error("tab1")
        val tab2 = vm.createTab("https://site2.example/watch") ?: error("tab2")

        vm.onBlobVideoDetected(tab2)
        vm.setUserAgentPreset(tab2, BrowserUserAgentPreset.DESKTOP_SAFARI)
        vm.updateFindQuery(tab2, "gyro")
        vm.onFindResult(tab2, activeMatchOrdinal = 0, numberOfMatches = 5, isDoneCounting = true)

        assertTrue(vm.uiState.value.hasBlobVideo)
        assertEquals(BrowserUserAgentPreset.DESKTOP_SAFARI, vm.uiState.value.userAgentPreset)
        assertTrue(vm.uiState.value.isDesktopMode)
        assertEquals(1, vm.uiState.value.findActiveMatch)
        assertEquals(5, vm.uiState.value.findMatchCount)

        vm.selectTab(tab1)
        assertTrue(!vm.uiState.value.hasBlobVideo)
        assertEquals(BrowserUserAgentPreset.DEFAULT, vm.uiState.value.userAgentPreset)
        assertTrue(!vm.uiState.value.isDesktopMode)
        assertEquals(0, vm.uiState.value.findMatchCount)

        vm.selectTab(tab2)
        assertTrue(vm.uiState.value.hasBlobVideo)
        assertEquals(BrowserUserAgentPreset.DESKTOP_SAFARI, vm.uiState.value.userAgentPreset)
        vm.clearSniffedItems(tab2)
        assertTrue(!vm.uiState.value.hasBlobVideo)
    }

    @Test
    fun viewModel_batchDownloadQueuesSupportedAndSkipsDashAndFailed() = runTest(testDispatcher) {
        val historyRepo = mockk<BrowserHistoryRepository>(relaxed = true)
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        val prober = mockk<StreamUrlProber>(relaxed = true)
        val dummyTask = mockk<DownloadTask>(relaxed = true)
        val bestVariant = HlsResolvedVariant(
            variant = HlsVariant("https://cdn.example/1080.m3u8", 5_000_000L, 1920, 1080, null),
            durationSec = 60.0,
            estimatedBytes = 30_000_000L,
            hasFmp4 = false,
            hasSeparateTracks = false,
        )
        coEvery { downloadRepo.probeHlsUrl("https://cdn.example/master.m3u8", any()) } returns
            HlsProbeResult.ReadyMaster("https://cdn.example/master.m3u8", listOf(bestVariant))
        coEvery { downloadRepo.probeHlsUrl("https://cdn.example/live.m3u8", any()) } returns
            HlsProbeResult.LiveNotSupported
        coEvery { downloadRepo.enqueueHlsUrl(any(), any(), any(), any(), any(), any()) } returns dummyTask
        coEvery { downloadRepo.enqueueUrl(any(), any(), any(), any()) } returns dummyTask

        val vm = createViewModel(historyRepo = historyRepo, downloadRepo = downloadRepo, prober = prober)
        val tabId = vm.createTab("https://site.example/watch") ?: error("tabId")
        val events = mutableListOf<BrowserUiEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource("https://cdn.example/master.m3u8", "https://site.example/watch", "Master", detectedAtMs = 1L),
        )
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource("https://cdn.example/live.m3u8", "https://site.example/watch", "Live", detectedAtMs = 2L),
        )
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource("https://cdn.example/clip.mp4", "https://site.example/watch", "Clip", contentLengthBytes = 2_000_000L, detectedAtMs = 3L),
        )
        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource("https://cdn.example/manifest.mpd", "https://site.example/watch", "Dash", detectedAtMs = 4L),
        )
        advanceUntilIdle()

        vm.downloadSniffedItems(vm.uiState.value.sniffedItems)
        // Duplicate tap before first batch finishes must be ignored.
        vm.downloadSniffedItems(vm.uiState.value.sniffedItems)
        advanceUntilIdle()

        val result = events.filterIsInstance<BrowserUiEvent.BatchDownloadResult>().single()
        assertEquals(2, result.queued)
        assertEquals(2, result.skipped)
        coVerify(exactly = 1) {
            downloadRepo.enqueueHlsUrl("https://cdn.example/master.m3u8", "https://cdn.example/1080.m3u8", "Master", 30_000_000L, any(), false)
        }
        coVerify(exactly = 1) {
            downloadRepo.enqueueUrl("https://cdn.example/clip.mp4", "Clip", 2_000_000L, any())
        }
        // Subsequent single-item download reuses cached HLS probe (still only 1 probe call).
        val master = vm.uiState.value.sniffedItems.first { it.url == "https://cdn.example/master.m3u8" }
        vm.downloadSniffedItem(master)
        advanceUntilIdle()
        coVerify(exactly = 1) { downloadRepo.probeHlsUrl("https://cdn.example/master.m3u8", any()) }
        collectJob.cancel()
    }

    @Test
    fun viewModel_togglesDeletesBookmarksAndTracksCurrentPageState() = runTest(testDispatcher) {
        val bookmarkRepo = mockk<BrowserBookmarkRepository>(relaxed = true)
        val saved = listOf(
            BrowserBookmark(
                url = "https://example.com/",
                title = "Example",
                host = "example.com",
                createdAtMs = 10L,
            ),
        )
        every { bookmarkRepo.observeBookmarks() } returns flowOf(saved)
        coEvery { bookmarkRepo.toggleBookmark("https://example.com/", "Example") } returns false
        coEvery { bookmarkRepo.toggleBookmark("https://new.example/watch", "New") } returns true

        val vm = createViewModel(bookmarkRepo = bookmarkRepo)
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.isCurrentPageBookmarked.collect {}
        }
        val events = mutableListOf<BrowserUiEvent>()
        val eventJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }
        val tabId = vm.createTab("https://example.com#section") ?: error("tabId")
        advanceUntilIdle()
        assertTrue(vm.isCurrentPageBookmarked.value)

        vm.toggleBookmark("https://example.com/", "Example")
        vm.toggleBookmark("https://new.example/watch", "New")
        vm.deleteBookmark("https://example.com/")
        advanceUntilIdle()

        assertEquals(
            listOf(BrowserUiEvent.BookmarkToggled(false), BrowserUiEvent.BookmarkToggled(true)),
            events,
        )
        coVerify(exactly = 1) { bookmarkRepo.deleteByUrl("https://example.com/") }
        vm.onUrlSubmitted(tabId, "https://other.example/")
        advanceUntilIdle()
        assertTrue(!vm.isCurrentPageBookmarked.value)
        collectJob.cancel()
        eventJob.cancel()
    }

    @Test
    fun viewModel_restoresSessionAndHandlesInitialUrl() = runTest(testDispatcher) {
        val sessionStore = mockk<BrowserSessionStore>(relaxed = true)
        coEvery { sessionStore.loadSession() } returns BrowserSessionSnapshot(
            tabs = listOf(
                BrowserTabSnapshot("t1", "https://one.example/", "One", isDesktopMode = false),
                BrowserTabSnapshot(
                    id = "t2",
                    url = "https://two.example/",
                    title = "Two",
                    isDesktopMode = true,
                    userAgentPreset = BrowserUserAgentPreset.DESKTOP_SAFARI.name,
                ),
            ),
            activeTabId = "t2",
        )

        val restoreSettings = defaultMockSettingsRepository(UserSettings(browserRestoreSession = true))
        val vm1 = createViewModel(sessionStore = sessionStore, settingsRepository = restoreSettings)
        vm1.ensureInitialTab(initialUrl = null)
        advanceUntilIdle()
        assertEquals(2, vm1.uiState.value.tabs.size)
        assertEquals("t2", vm1.uiState.value.activeTabId)
        assertEquals("https://two.example/", vm1.uiState.value.currentUrl)
        assertEquals(BrowserUserAgentPreset.DESKTOP_SAFARI, vm1.uiState.value.userAgentPreset)
        assertTrue(vm1.uiState.value.isDesktopMode)

        // When initialUrl is supplied alongside a non-empty restored tab, open it in a new focused tab.
        val vm2 = createViewModel(sessionStore = sessionStore, settingsRepository = restoreSettings)
        vm2.ensureInitialTab(initialUrl = "https://deep.example/video")
        advanceUntilIdle()
        assertEquals(3, vm2.uiState.value.tabs.size)
        assertEquals("https://deep.example/video", vm2.uiState.value.currentUrl)
        assertTrue(vm2.uiState.value.activeTabId != "t1" && vm2.uiState.value.activeTabId != "t2")
    }

    @Test
    fun viewModel_clearSessionForExitClearsStoreAndStartsFresh() = runTest(testDispatcher) {
        var saved: BrowserSessionSnapshot? = BrowserSessionSnapshot(
            tabs = listOf(
                BrowserTabSnapshot(
                    id = "t1",
                    url = "https://previous.example/watch",
                    title = "Previous",
                ),
            ),
            activeTabId = "t1",
        )
        val sessionStore = mockk<BrowserSessionStore>(relaxed = true)
        coEvery { sessionStore.loadSession() } answers { saved }
        coEvery { sessionStore.clearSession() } answers { saved = null }

        val restoreSettings = defaultMockSettingsRepository(UserSettings(browserRestoreSession = true))
        val vm = createViewModel(sessionStore = sessionStore, settingsRepository = restoreSettings)
        vm.ensureInitialTab(initialUrl = null)
        advanceUntilIdle()
        assertEquals("https://previous.example/watch", vm.uiState.value.currentUrl)

        vm.clearSessionForExit()
        advanceUntilIdle()
        coVerify(exactly = 1) { sessionStore.clearSession() }
        assertTrue(vm.uiState.value.tabs.isEmpty())
        assertNull(saved)

        vm.ensureInitialTab(initialUrl = null)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.tabs.size)
        assertEquals("", vm.uiState.value.currentUrl)
    }

    @Test
    fun viewModel_doesNotRestoreSessionAfterProcessKillWhenDisabled() = runTest(testDispatcher) {
        val sessionStore = mockk<BrowserSessionStore>(relaxed = true)
        coEvery { sessionStore.loadSession() } returns BrowserSessionSnapshot(
            tabs = listOf(
                BrowserTabSnapshot(
                    id = "t1",
                    url = "https://stale.example/watch",
                    title = "Stale",
                ),
            ),
            activeTabId = "t1",
        )
        val noRestoreSettings = defaultMockSettingsRepository(UserSettings(browserRestoreSession = false))
        val vm = createViewModel(sessionStore = sessionStore, settingsRepository = noRestoreSettings)
        vm.ensureInitialTab(initialUrl = null)
        advanceUntilIdle()

        coVerify(exactly = 1) { sessionStore.clearSession() }
        coVerify(exactly = 0) { sessionStore.loadSession() }
        assertEquals(1, vm.uiState.value.tabs.size)
        assertEquals("", vm.uiState.value.currentUrl)
    }

    @Test
    fun normalizeBrowserInput_supportsAllSearchEngines() {
        assertEquals(
            "https://www.bing.com/search?q=gyro+player",
            normalizeBrowserInput("gyro player", BrowserSearchEngine.BING),
        )
        assertEquals(
            "https://www.google.com/search?q=gyro+player",
            normalizeBrowserInput("gyro player", BrowserSearchEngine.GOOGLE),
        )
        assertEquals(
            "https://www.baidu.com/s?wd=gyro+player",
            normalizeBrowserInput("gyro player", BrowserSearchEngine.BAIDU),
        )
        assertEquals(
            "https://duckduckgo.com/?q=gyro+player",
            normalizeBrowserInput("gyro player", BrowserSearchEngine.DUCKDUCKGO),
        )
    }

    @Test
    fun viewModel_appliesDesktopModeByDefaultToNewTabs() = runTest(testDispatcher) {
        val settingsRepo = defaultMockSettingsRepository(
            UserSettings(
                browserBottomAddressBar = true,
                browserSearchEngine = BrowserSearchEngine.GOOGLE.key,
                browserDesktopModeByDefault = true,
                browserRestoreSession = true,
            ),
        )
        val vm = createViewModel(settingsRepository = settingsRepo)
        val collectJob = launch { vm.preferences.collect {} }
        vm.ensureInitialTab(initialUrl = null)
        advanceUntilIdle()

        assertTrue(vm.preferences.value.bottomAddressBar)
        assertEquals(BrowserSearchEngine.GOOGLE, vm.preferences.value.searchEngine)
        assertTrue(vm.preferences.value.desktopModeByDefault)
        assertTrue(vm.preferences.value.restoreSession)
        assertTrue(vm.uiState.value.isDesktopMode)
        assertEquals(BrowserUserAgentPreset.DESKTOP_CHROME, vm.uiState.value.userAgentPreset)
        collectJob.cancel()
    }

    @Test
    fun parseJsPayload_handlesSpaRouteChangeEvent() {
        val parsed = BrowserSnifferBridge.parseJsPayload(
            """{"source":"SPA_ROUTE","url":"https://site.example/watch/ep2"}""",
        )
        assertNotNull(parsed)
        assertTrue(parsed!!.isRouteChanged)
        assertEquals("https://site.example/watch/ep2", parsed.url)
    }

    @Test
    fun viewModel_onSpaRouteChangedClearsPreviousSniffedItemsAndUpdatesUrl() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.ensureInitialTab("https://site.example/watch/ep1")
        advanceUntilIdle()
        val tabId = vm.uiState.value.activeTabId!!

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/ep1/master.m3u8",
                pageUrl = "https://site.example/watch/ep1",
                mimeType = "application/vnd.apple.mpegurl",
            ),
        )
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.sniffedItems.size)

        vm.onSpaRouteChanged(tabId, "https://site.example/watch/ep2")
        advanceUntilIdle()
        assertEquals("https://site.example/watch/ep2", vm.uiState.value.currentUrl)
        assertTrue(vm.uiState.value.sniffedItems.isEmpty())
    }

    @Test
    fun viewModel_navigateHomeClearsBackAndRemembersForwardUrl() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.ensureInitialTab("https://site.example/watch/ep1")
        advanceUntilIdle()
        val tabId = vm.uiState.value.activeTabId!!

        vm.onPageFinished(tabId, "https://site.example/watch/ep1", "Ep1", canGoBack = true, canGoForward = true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canGoBack)
        assertTrue(vm.uiState.value.canGoForward)

        vm.navigateHome(tabId)
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.currentUrl)
        assertFalse(vm.uiState.value.canGoBack)
        assertTrue(vm.uiState.value.canGoForward)
        assertEquals("https://site.example/watch/ep1", vm.consumeStartPageForwardUrl(tabId))
        assertNull(vm.consumeStartPageForwardUrl(tabId))

        // Restoring a parked WebView reinstates its URL, title, and multi-step history flags.
        vm.restoreParkedPage(
            tabId,
            ParkedTabRestoreInfo(
                url = "https://site.example/watch/ep1",
                title = "Ep1",
                canGoBack = false,
                canGoForward = true,
            ),
        )
        advanceUntilIdle()
        assertEquals("https://site.example/watch/ep1", vm.uiState.value.currentUrl)
        assertEquals("Ep1", vm.uiState.value.currentTitle)
        assertFalse(vm.uiState.value.canGoBack)
        assertTrue(vm.uiState.value.canGoForward)
        assertNull(vm.consumeStartPageForwardUrl(tabId))
    }

    @Test
    fun viewModel_restoreSessionReusesMatchingTabAndUsesSavedSearchEngine() = runTest(testDispatcher) {
        val savedSession = BrowserSessionSnapshot(
            tabs = listOf(
                BrowserTabSnapshot(id = "t1", url = "https://a.example/page", title = "A"),
                BrowserTabSnapshot(id = "t2", url = "https://b.example/watch", title = "B"),
            ),
            activeTabId = "t1",
        )
        val sessionStore = mockk<BrowserSessionStore>(relaxed = true).apply {
            coEvery { loadSession() } returns savedSession
        }
        val settingsRepo = defaultMockSettingsRepository(
            UserSettings(browserRestoreSession = true, browserSearchEngine = "yandex"),
        )
        val vm = createViewModel(sessionStore = sessionStore, settingsRepository = settingsRepo)
        vm.ensureInitialTab("https://B.EXAMPLE:443/watch#player")
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.tabs.size)
        assertEquals("t2", vm.uiState.value.activeTabId)

        val vmSearch = createViewModel(sessionStore = sessionStore, settingsRepository = settingsRepo)
        vmSearch.ensureInitialTab("gyro video")
        advanceUntilIdle()
        assertEquals("https://yandex.com/search/?text=gyro+video", vmSearch.uiState.value.currentUrl)
    }

    @Test
    fun parseJsPayload_parsesPosterUrlAndPagePosterEvent() {
        val candidate = BrowserSnifferBridge.parseJsPayload(
            """{"source":"DOM_VIDEO","url":"https://cdn.example/v.mp4","posterUrl":"https://cdn.example/poster.jpg"}""",
        )
        assertNotNull(candidate)
        assertFalse(candidate!!.isPagePoster)
        assertEquals("https://cdn.example/poster.jpg", candidate.posterUrl)

        val pagePoster = BrowserSnifferBridge.parseJsPayload(
            """{"source":"PAGE_POSTER","url":"https://cdn.example/og.jpg"}""",
        )
        assertNotNull(pagePoster)
        assertTrue(pagePoster!!.isPagePoster)
        assertEquals("https://cdn.example/og.jpg", pagePoster.posterUrl)
    }

    @Test
    fun viewModel_onPagePosterDetectedBackfillsExistingSniffedItems() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.ensureInitialTab("https://site.example/watch/ep1")
        advanceUntilIdle()
        val tabId = vm.uiState.value.activeTabId!!

        vm.onRawMediaCandidate(
            tabId,
            RawNetworkResource(
                url = "https://cdn.example/ep1/video.mp4",
                pageUrl = "https://site.example/watch/ep1",
                mimeType = "video/mp4",
            ),
        )
        advanceUntilIdle()
        assertNull(vm.uiState.value.sniffedItems.single().posterUrl)

        vm.onPagePosterDetected(
            tabId = tabId,
            pageUrl = "https://site.example/watch/ep1",
            posterUrl = "https://cdn.example/ep1/cover.jpg",
        )
        advanceUntilIdle()
        assertEquals(
            "https://cdn.example/ep1/cover.jpg",
            vm.uiState.value.sniffedItems.single().posterUrl,
        )
    }
}
