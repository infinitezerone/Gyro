package dev.gyro.feature.remote

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.remote.StreamProbeResult
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.repository.FakePlaybackHistoryRepository
import dev.gyro.core.testing.util.TestNetworkMonitor
import dev.gyro.core.testing.rules.MockUriRule
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkSourcesViewModelTest {

    @get:Rule
    val mockUri = MockUriRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var historyRepo: FakePlaybackHistoryRepository
    private lateinit var mediaRepo: MediaRepository
    private lateinit var defaultSettingsRepo: SettingsRepository
    private lateinit var m3uImportRepo: M3uImportRepository
    private lateinit var favoritesRepo: FavoritesRepository



    private fun createNetworkViewModel(
        settingsRepository: SettingsRepository = defaultSettingsRepo,
        favoritesRepository: FavoritesRepository = favoritesRepo,
        m3uImportRepository: M3uImportRepository = m3uImportRepo,
        remoteSourceRepository: RemoteSourceRepository = mockk<RemoteSourceRepository>(relaxed = true) {
            every { observeSources() } returns flowOf(emptyList())
        },
        browserHistoryRepository: BrowserHistoryRepository = mockk(relaxed = true) {
            every { observeHistory() } returns flowOf(emptyList())
            every { observeRecent(any()) } returns flowOf(emptyList())
        },
        streamUrlProber: StreamUrlProber = object : StreamUrlProber {
            override suspend fun probe(url: String, headers: Map<String, String>) = StreamProbeResult.Ok
        },
    ): NetworkSourcesViewModel = NetworkSourcesViewModel(
        remoteSourceRepository = remoteSourceRepository,
        deleteRemoteSourceUseCase = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
        testRemoteSourceUseCase = mockk<TestRemoteSourceUseCase>(relaxed = true),
        m3uImportRepository = m3uImportRepository,
        settingsRepository = settingsRepository,
        playbackHistoryRepository = historyRepo,
        browserHistoryRepository = browserHistoryRepository,
        favoritesRepository = favoritesRepository,
        mediaItemActions = ManageMediaItemActionsUseCase(mediaRepo, favoritesRepository),
        streamUrlProber = streamUrlProber,
        remoteConnectionStatusStore = RemoteConnectionStatusStore(),
        networkMonitor = TestNetworkMonitor(),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        historyRepo = FakePlaybackHistoryRepository()
        mediaRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(
                dev.gyro.core.common.permission.MediaPermissionState(),
            )
        }
        defaultSettingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns flowOf(UserSettings())
        }
        m3uImportRepo = mockk(relaxed = true)
        favoritesRepo = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
            every { observeFolders() } returns flowOf(emptyList())
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun recordNetworkStream_savesEntryInHistory() = runTest(testDispatcher) {
        val streamUri = TestUri("http://example.com/video.mp4")

        createNetworkViewModel().recordNetworkStream(streamUri)
        advanceUntilIdle()

        val progress = historyRepo.getProgress(streamUri)
        assertEquals(streamUri.toString(), progress?.uriString)
    }

    @Test
    fun isValidStreamUrl_validatesProtocolsCorrectly() {
        assertTrue(isValidStreamUrl("http://example.com/test.mp4"))
        assertTrue(isValidStreamUrl("https://example.com/live.m3u8"))
        assertTrue(isValidStreamUrl("rtsp://192.168.1.200/ch0"))
        assertTrue(isValidStreamUrl("rtmp://live.stream.net/app/live"))
        assertTrue(isValidStreamUrl("mms://stream.wmv"))
        assertTrue(isValidStreamUrl("ftp://server/video.mkv"))

        assertFalse(isValidStreamUrl("content://media/external/video/media/1"))
        assertFalse(isValidStreamUrl("file:///sdcard/video.mp4"))
        assertFalse(isValidStreamUrl("hello world"))
        assertFalse(isValidStreamUrl(""))
    }

    @Test
    fun openNetworkLink_resolvesMultiChannelM3uIntoPlaylistWithoutSavingUnlessRequested() = runTest(testDispatcher) {
        val m3uBody = """
            #EXTM3U
            #EXTINF:-1,CCTV 1
            https://cdn.example.com/cctv1.m3u8
            #EXTINF:-1,CCTV 2
            https://cdn.example.com/cctv2.m3u8
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) = M3uDocument("local", M3uPlaylistParser.parse(m3uBody))
            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                M3uDocument("channels", M3uPlaylistParser.parse(m3uBody, url), url)
        }
        val favoritesRepo = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val vm = createNetworkViewModel(favoritesRepository = favoritesRepo, m3uImportRepository = m3uRepo)

        var playedItem: VideoMediaItem? = null
        var playedQueue: List<VideoMediaItem> = emptyList()
        var doneCalled = false
        vm.openNetworkLink(
            url = "https://iptv.example.com/channels.m3u8",
            onPlaySingle = { _, _ -> },
            onPlayPlaylist = { first, queue, _ ->
                playedItem = first
                playedQueue = queue
            },
            onDone = { doneCalled = true },
        )
        advanceUntilIdle()

        assertTrue(doneCalled)
        assertEquals("CCTV 1", playedItem?.displayName)
        assertEquals(listOf("CCTV 1", "CCTV 2"), playedQueue.map { it.displayName })
        coVerify(exactly = 0) { favoritesRepo.createFolder(any(), any()) }
        coVerify(exactly = 0) { favoritesRepo.addItems(any(), any()) }
    }

    @Test
    fun openNetworkLink_fallsBackToSingleStreamForHlsMediaPlaylist() = runTest(testDispatcher) {
        val hlsBody = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg1.ts
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) = M3uDocument("live", M3uPlaylistParser.parse(hlsBody))
            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                M3uDocument("live", M3uPlaylistParser.parse(hlsBody, url), url)
        }
        val vm = createNetworkViewModel(m3uImportRepository = m3uRepo)

        var singleUri: Uri? = null
        var playlistCalled = false
        vm.openNetworkLink(
            url = "https://cdn.example.com/live/master.m3u8",
            onPlaySingle = { uri, _ -> singleUri = uri },
            onPlayPlaylist = { _, _, _ -> playlistCalled = true },
        )
        advanceUntilIdle()

        assertFalse(playlistCalled)
        assertEquals("https://cdn.example.com/live/master.m3u8", singleUri?.toString())
    }

    @Test
    fun networkViewModel_resolvesDirectStreamWithoutNetworkFetch() = runTest(testDispatcher) {
        var fetchCalls = 0
        val countingM3u = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) = error("unused")
            override suspend fun loadFromUrl(url: String, headers: Map<String, String>): M3uDocument {
                fetchCalls++
                error("should not probe mp4")
            }
        }
        val vm = createNetworkViewModel(m3uImportRepository = countingM3u)

        val resolved = vm.resolveNetworkLink(
            url = "https://cdn.example.com/movie.mp4",
            headers = mapOf("Referer" to "https://cdn.example.com"),
        )
        assertTrue(resolved is ResolvedStreamMedia.Single)
        assertEquals(0, fetchCalls)
    }

    @Test
    fun networkSortOrder_roundTripsThroughSettingsValueWithSafeFallback() {
        val networkOrder = NetworkSourceSortOrder(field = NetworkSourceSortField.STATUS, isAscending = false)
        assertEquals(networkOrder, NetworkSourceSortOrder.fromSettingsValue(networkOrder.toSettingsValue()))
        assertEquals(NetworkSourceSortOrder(), NetworkSourceSortOrder.fromSettingsValue("INVALID"))
    }

    @Test
    fun networkSortOrder_persistsViaSettingsRepository() = runTest(testDispatcher) {
        val settingsState = MutableStateFlow(UserSettings())
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns settingsState
            io.mockk.coEvery { setNetworkSourceSortOrder(any()) } coAnswers {
                settingsState.value = settingsState.value.copy(networkSourceSortOrder = firstArg())
                settingsState.value
            }
        }
        val vm = createNetworkViewModel(settingsRepository = settingsRepo)

        var latestSortOrder: NetworkSourceSortOrder? = null
        val sortJob = launch { vm.sortOrder.collect { latestSortOrder = it } }
        advanceUntilIdle()

        vm.setSortOrder(NetworkSourceSortOrder(NetworkSourceSortField.HOST, isAscending = false))
        advanceUntilIdle()

        assertEquals(
            NetworkSourceSortOrder(NetworkSourceSortField.HOST, isAscending = false),
            latestSortOrder,
        )
        sortJob.cancel()
    }

    @Test
    fun probeStreamUrl_delegatesToStreamUrlProber() = runTest(testDispatcher) {
        var receivedUrl: String? = null
        var receivedHeaders: Map<String, String> = emptyMap()
        val fakeProber = object : StreamUrlProber {
            override suspend fun probe(url: String, headers: Map<String, String>): StreamProbeResult {
                receivedUrl = url
                receivedHeaders = headers
                return StreamProbeResult.NotMediaHtml("text/html")
            }
        }
        val vm = createNetworkViewModel(streamUrlProber = fakeProber)

        val result = vm.probeStreamUrl(
            url = "https://example.com/item/1",
            headers = mapOf("X-Token" to "abc"),
        )

        assertEquals(StreamProbeResult.NotMediaHtml("text/html"), result)
        assertEquals("https://example.com/item/1", receivedUrl)
        assertEquals(mapOf("X-Token" to "abc"), receivedHeaders)
    }

    @Test
    fun recentHubFlows_filterNetworkStreamsAndCapItemsAtFour() = runTest(testDispatcher) {
        historyRepo.saveProgress(TestUri("content://media/external/video/media/1"), 0L, 0L, "Local Clip")
        for (i in 1..6) {
            historyRepo.saveProgress(TestUri("https://cdn.example.com/video_$i.mp4"), 0L, 0L, "Stream $i")
        }
        val visits = (1..6).map { i ->
            BrowserHistoryEntry(
                url = "https://site$i.example/watch",
                title = "Site $i",
                host = "site$i.example",
                visitedAtMs = i * 1_000L,
            )
        }
        val browserRepo = mockk<BrowserHistoryRepository>(relaxed = true) {
            every { observeHistory() } returns flowOf(visits)
            every { observeRecent(any()) } answers { flowOf(visits.take(firstArg())) }
        }
        val vm = createNetworkViewModel(browserHistoryRepository = browserRepo)

        var latestStreams: List<PlaybackProgress> = emptyList()
        var latestVisits: List<BrowserHistoryEntry> = emptyList()
        val streamsJob = launch { vm.recentNetworkStreams.collect { latestStreams = it } }
        val visitsJob = launch { vm.recentBrowserHistory.collect { latestVisits = it } }
        advanceUntilIdle()

        assertEquals(4, latestStreams.size)
        assertTrue(latestStreams.all { PlaybackProgress.isNetworkStreamUri(it.uriString) })
        assertEquals(4, latestVisits.size)
        assertEquals("https://site1.example/watch", latestVisits.first().url)

        streamsJob.cancel()
        visitsJob.cancel()
    }

    @Test
    fun remoteSourcesSnapshot_transitionsFromLoadingToLoaded() = runTest(testDispatcher) {
        val sourcesFlow = kotlinx.coroutines.flow.MutableSharedFlow<List<RemoteSource>>(replay = 0)
        val remoteRepo = mockk<RemoteSourceRepository>(relaxed = true) {
            every { observeSources() } returns sourcesFlow
        }
        val vm = createNetworkViewModel(remoteSourceRepository = remoteRepo)

        val snapshots = mutableListOf<RemoteSourcesSnapshot>()
        val job = launch { vm.remoteSourcesSnapshot.collect { snapshots += it } }
        advanceUntilIdle()

        assertEquals(false, snapshots.last().isLoaded)
        assertTrue(snapshots.last().items.isEmpty())

        sourcesFlow.emit(emptyList())
        advanceUntilIdle()
        assertEquals(true, snapshots.last().isLoaded)
        assertTrue(snapshots.last().items.isEmpty())

        val source = RemoteSource(
            id = "s1",
            type = RemoteSourceType.WEBDAV,
            name = "NAS",
            host = "192.168.1.2",
            port = 80,
        )
        sourcesFlow.emit(listOf(source))
        advanceUntilIdle()
        assertEquals(listOf(source), snapshots.last().items)

        job.cancel()
    }

    @Test
    fun favoriteFolders_streamsDirectlyFromFavoritesRepository() = runTest(testDispatcher) {
        val folder = FavoriteNode(
            id = "f1",
            parentId = null,
            isFolder = true,
            title = "IPTV",
            targetUri = "",
            createdAtEpochMs = 1L,
        )
        val repo = mockk<FavoritesRepository>(relaxed = true) {
            every { observeFolders() } returns flowOf(listOf(folder))
        }
        val vm = createNetworkViewModel(favoritesRepository = repo)

        var latest: List<FavoriteNode> = emptyList()
        val job = launch { vm.favoriteFolders.collect { latest = it } }
        advanceUntilIdle()

        assertEquals(listOf(folder), latest)
        job.cancel()
    }

    @Test
    fun deleteRemoteSource_emitsTypedDeletedEvent() = runTest(testDispatcher) {
        val vm = createNetworkViewModel()
        val received = mutableListOf<NetworkSourcesUiEvent>()
        val job = launch { vm.events.collect { received += it } }

        vm.deleteRemoteSource("s1")
        advanceUntilIdle()

        assertEquals(listOf(NetworkSourcesUiEvent.RemoteSourceDeleted), received)
        job.cancel()
    }

    @Test
    fun hubSnapshot_waitsForAllStreamsBeforeMarkingLoaded() = runTest(testDispatcher) {
        val sourcesFlow = kotlinx.coroutines.flow.MutableSharedFlow<List<RemoteSource>>(replay = 0)
        val browserFlow = kotlinx.coroutines.flow.MutableSharedFlow<List<BrowserHistoryEntry>>(replay = 0)
        val remoteRepo = mockk<RemoteSourceRepository>(relaxed = true) {
            every { observeSources() } returns sourcesFlow
        }
        val browserRepo = mockk<BrowserHistoryRepository>(relaxed = true) {
            every { observeRecent(any()) } returns browserFlow
        }
        val vm = createNetworkViewModel(
            remoteSourceRepository = remoteRepo,
            browserHistoryRepository = browserRepo,
        )

        val snapshots = mutableListOf<NetworkHubSnapshot>()
        val job = launch { vm.hubSnapshot.collect { snapshots += it } }
        advanceUntilIdle()

        assertFalse(snapshots.last().isLoaded)

        val source = RemoteSource(
            id = "s1",
            type = RemoteSourceType.WEBDAV,
            name = "NAS",
            host = "192.168.1.2",
            port = 80,
        )
        sourcesFlow.emit(listOf(source))
        advanceUntilIdle()
        // 浏览记录尚未到达，不应提前把页面切成已加载
        assertFalse(snapshots.last().isLoaded)

        val visit = BrowserHistoryEntry(
            url = "https://example.com",
            title = "Example",
            host = "example.com",
            visitedAtMs = 1_000L,
        )
        browserFlow.emit(listOf(visit))
        advanceUntilIdle()

        assertTrue(snapshots.last().isLoaded)
        assertEquals(listOf(source), snapshots.last().remoteSources)
        assertEquals(listOf(visit), snapshots.last().recentBrowserHistory)
        job.cancel()
    }
}
