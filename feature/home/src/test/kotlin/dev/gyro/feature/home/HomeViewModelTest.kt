package dev.gyro.feature.home

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var historyRepo: FakePlaybackHistoryRepository
    private lateinit var mediaRepo: MediaRepository
    private lateinit var customFolderRepo: CustomFolderRepository
    private lateinit var observeMediaFeedUseCase: ObserveMediaFeedUseCase
    private lateinit var defaultSettingsRepo: SettingsRepository
    private lateinit var m3uImportRepo: M3uImportRepository
    private lateinit var favoritesRepo: FavoritesRepository
    private lateinit var networkViewModel: NetworkSourcesViewModel
    private lateinit var historyViewModel: HistoryViewModel

    private class FakePlaybackHistoryRepository : PlaybackHistoryRepository {
        private val storage = mutableMapOf<String, PlaybackProgress>()
        private val _flow = MutableStateFlow<List<PlaybackProgress>>(emptyList())

        override val progressMap: Flow<Map<String, PlaybackProgress>> =
            _flow.map { list -> list.associateBy { it.uriString } }

        override val recentHistory: Flow<List<PlaybackProgress>> = _flow

        override fun saveProgress(
            uri: Uri,
            positionMs: Long,
            durationMs: Long,
            title: String,
            perFileState: PerFilePlaybackState?,
            videoWidth: Int,
            videoHeight: Int,
            isHdr: Boolean,
            httpHeaders: Map<String, String>?,
        ) {
            val previous = storage[uri.toString()]
            val hasDims = videoWidth > 0 && videoHeight > 0
            val effectiveWidth = if (hasDims) videoWidth else (previous?.videoWidth ?: 0)
            val effectiveHeight = if (hasDims) videoHeight else (previous?.videoHeight ?: 0)
            val effectiveIsHdr = if (hasDims) isHdr else (previous?.isHdr ?: isHdr)
            val effectiveHeadersRaw = httpHeaders?.let(dev.gyro.core.model.CustomHttpHeaders::serialize)
                ?: previous?.httpHeadersRaw.orEmpty()
            val item = PlaybackProgress(
                uriString = uri.toString(),
                positionMs = positionMs,
                durationMs = durationMs,
                lastPlayedTimestamp = System.currentTimeMillis(),
                title = title,
                videoWidth = effectiveWidth,
                videoHeight = effectiveHeight,
                isHdr = effectiveIsHdr,
                perFileState = perFileState,
                httpHeadersRaw = effectiveHeadersRaw,
            )
            storage[uri.toString()] = item
            _flow.value = storage.values.sortedByDescending { it.lastPlayedTimestamp }
        }

        override suspend fun getProgress(uri: Uri): PlaybackProgress? = storage[uri.toString()]

        override suspend fun deleteProgress(uri: Uri) {
            storage.remove(uri.toString())
            _flow.value = storage.values.sortedByDescending { it.lastPlayedTimestamp }
        }
    }

    private fun createLocalViewModel(
        feedUseCase: ObserveMediaFeedUseCase = observeMediaFeedUseCase,
        mediaRepository: MediaRepository = mediaRepo,
        settingsRepository: SettingsRepository = defaultSettingsRepo,
        m3uImportRepository: M3uImportRepository = m3uImportRepo,
    ): LocalLibraryViewModel = LocalLibraryViewModel(
        observeMediaFeedUseCase = feedUseCase,
        getPlaybackQueueUseCase = GetPlaybackQueueUseCase(mediaRepository, settingsRepository),
        mediaRepository = mediaRepository,
        customFolderRepository = customFolderRepo,
        settingsRepository = settingsRepository,
        playbackHistoryRepository = historyRepo,
        m3uImportRepository = m3uImportRepository,
    )

    private fun createNetworkViewModel(
        settingsRepository: SettingsRepository = defaultSettingsRepo,
        favoritesRepository: FavoritesRepository = favoritesRepo,
        m3uImportRepository: M3uImportRepository = m3uImportRepo,
    ): NetworkSourcesViewModel = NetworkSourcesViewModel(
        remoteSourceRepository = mockk<RemoteSourceRepository>(relaxed = true) {
            every { observeSources() } returns flowOf(emptyList())
        },
        deleteRemoteSourceUseCase = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
        testRemoteSourceUseCase = mockk<TestRemoteSourceUseCase>(relaxed = true),
        m3uImportRepository = m3uImportRepository,
        settingsRepository = settingsRepository,
        playbackHistoryRepository = historyRepo,
        favoritesRepository = favoritesRepository,
        mediaItemActions = ManageMediaItemActionsUseCase(mediaRepo, favoritesRepository),
        remoteConnectionStatusStore = RemoteConnectionStatusStore(),
    )

    private fun createHistoryViewModel(
        mediaRepository: MediaRepository = mediaRepo,
        favoritesRepository: FavoritesRepository = favoritesRepo,
    ): HistoryViewModel = HistoryViewModel(
        playbackHistoryRepository = historyRepo,
        mediaRepository = mediaRepository,
        customFolderRepository = customFolderRepo,
        favoritesRepository = favoritesRepository,
        mediaItemActions = ManageMediaItemActionsUseCase(mediaRepository, favoritesRepository),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { TestUri(firstArg()) }
        historyRepo = FakePlaybackHistoryRepository()
        mediaRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(MediaPermissionState())
        }
        customFolderRepo = mockk(relaxed = true) {
            every { savedFolderUris } returns flowOf(emptySet())
        }
        observeMediaFeedUseCase = mockk(relaxed = true) {
            every { this@mockk.invoke(any()) } returns flowOf(MediaFeedState.Loading)
        }
        defaultSettingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns flowOf(UserSettings())
        }
        m3uImportRepo = mockk(relaxed = true)
        favoritesRepo = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        networkViewModel = createNetworkViewModel()
        historyViewModel = createHistoryViewModel()
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        Dispatchers.resetMain()
    }

    @Test
    fun recentHistory_exposesAllPlaybackRecords() = runTest(testDispatcher) {
        val streamUri1 = TestUri("https://example.com/live/stream.m3u8")
        val streamUri2 = TestUri("rtsp://192.168.1.100:554/live")
        val localUri = TestUri("content://media/external/video/media/100")

        historyRepo.saveProgress(streamUri1, positionMs = 10_000L, durationMs = 0L, title = "HLS Stream")
        historyRepo.saveProgress(localUri, positionMs = 25_000L, durationMs = 60_000L, title = "Local Movie")
        historyRepo.saveProgress(streamUri2, positionMs = 0L, durationMs = 0L, title = "RTSP Camera")

        val snapshots = mutableListOf<List<PlaybackProgress>>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            historyViewModel.recentHistory.collect { snapshots.add(it) }
        }

        advanceUntilIdle()

        val latest = snapshots.last()
        assertEquals(3, latest.size)
        assertTrue(latest.any { it.uriString == streamUri1.toString() })
        assertTrue(latest.any { it.uriString == streamUri2.toString() })
        assertTrue(latest.any { it.uriString == localUri.toString() })

        collectJob.cancel()
    }

    @Test
    fun recordNetworkStream_savesEntryInHistory() = runTest(testDispatcher) {
        val streamUri = TestUri("http://example.com/video.mp4")

        networkViewModel.recordNetworkStream(streamUri)
        advanceUntilIdle()

        val progress = historyRepo.getProgress(streamUri)
        assertEquals(streamUri.toString(), progress?.uriString)
    }

    @Test
    fun deletePlaybackRecord_deletesEntryFromHistory() = runTest(testDispatcher) {
        val streamUri = TestUri("https://live.example.com/playlist.m3u8")

        networkViewModel.recordNetworkStream(streamUri)
        advanceUntilIdle()
        assertEquals(streamUri.toString(), historyRepo.getProgress(streamUri)?.uriString)

        networkViewModel.deletePlaybackRecord(streamUri)
        advanceUntilIdle()

        assertNull(historyRepo.getProgress(streamUri))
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
    fun uiState_initialValueReflectsExistingMediaPermissionBeforeCombineEmits() = runTest(testDispatcher) {
        val grantedRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(
                MediaPermissionState(
                    snapshot = MediaPermissionSnapshot(granted = true, isPartial = false),
                    isPermanentlyDenied = false,
                )
            )
            every { observeIsSyncing() } returns MutableStateFlow(false)
            every { observeVideos() } returns MutableStateFlow(null)
        }
        val vm = createLocalViewModel(mediaRepository = grantedRepo)

        assertTrue(vm.uiState.value.hasPermission)
        assertFalse(vm.uiState.value.isLocalAccessResolved)

        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLocalAccessResolved)
        collectJob.cancel()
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
    fun localFolderViewAndSort_persistViaSettingsRepository() = runTest(testDispatcher) {
        every { mediaRepo.observeIsSyncing() } returns MutableStateFlow(false)
        every { mediaRepo.observeVideos() } returns MutableStateFlow(emptyList())
        val settingsState = MutableStateFlow(UserSettings())
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns settingsState
            coEvery { setLocalFolderViewMode(any()) } coAnswers {
                settingsState.value = settingsState.value.copy(localFolderViewMode = firstArg())
                settingsState.value
            }
            coEvery { setLocalFolderSortOrder(any()) } coAnswers {
                settingsState.value = settingsState.value.copy(localFolderSortOrder = firstArg())
                settingsState.value
            }
            coEvery { setNetworkSourceViewMode(any()) } coAnswers {
                settingsState.value = settingsState.value.copy(networkSourceViewMode = firstArg())
                settingsState.value
            }
            coEvery { setNetworkSourceSortOrder(any()) } coAnswers {
                settingsState.value = settingsState.value.copy(networkSourceSortOrder = firstArg())
                settingsState.value
            }
        }
        val localVm = createLocalViewModel(settingsRepository = settingsRepo)
        val netVm = createNetworkViewModel(settingsRepository = settingsRepo)

        var latestLocalState: LocalLibraryUiState? = null
        var latestNetworkViewMode: NetworkSourceViewMode? = null
        var latestNetworkSortOrder: NetworkSourceSortOrder? = null
        val localJob = launch { localVm.uiState.collect { latestLocalState = it } }
        val netModeJob = launch { netVm.viewMode.collect { latestNetworkViewMode = it } }
        val netSortJob = launch { netVm.sortOrder.collect { latestNetworkSortOrder = it } }
        advanceUntilIdle()

        localVm.setLocalFolderViewMode(dev.gyro.feature.home.component.FolderViewMode.LIST)
        localVm.setLocalFolderSortOrder(dev.gyro.feature.home.component.FolderSortOrder.VIDEO_COUNT_DESC)
        netVm.setViewMode(NetworkSourceViewMode.LIST)
        netVm.setSortOrder(NetworkSourceSortOrder(NetworkSourceSortField.HOST, isAscending = false))
        advanceUntilIdle()

        assertEquals(dev.gyro.feature.home.component.FolderViewMode.LIST, latestLocalState?.localFolderViewMode)
        assertEquals(
            dev.gyro.feature.home.component.FolderSortOrder.VIDEO_COUNT_DESC,
            latestLocalState?.localFolderSortOrder,
        )
        assertEquals(NetworkSourceViewMode.LIST, latestNetworkViewMode)
        assertEquals(
            NetworkSourceSortOrder(NetworkSourceSortField.HOST, isAscending = false),
            latestNetworkSortOrder,
        )
        localJob.cancel()
        netModeJob.cancel()
        netSortJob.cancel()
    }

    @Test
    fun playbackQueueFor_queriesSelectedFolderEvenWhenAllLibraryFeedIsReady() = runTest(testDispatcher) {
        val show1Ep1 = VideoMediaItem(
            id = 1L,
            uriString = "content://media/1",
            displayName = "s1e1.mkv",
            durationMs = 10_000L,
            sizeBytes = 100L,
            width = 1920,
            height = 1080,
            dateModified = 200L,
            folderName = "S1",
            folderKey = "ms:Show1/S1",
        )
        val show2Ep1 = VideoMediaItem(
            id = 2L,
            uriString = "content://media/2",
            displayName = "s2e1.mkv",
            durationMs = 10_000L,
            sizeBytes = 100L,
            width = 1920,
            height = 1080,
            dateModified = 100L,
            folderName = "S1",
            folderKey = "ms:Show2/S1",
        )
        val allReady = MediaFeedState.Ready(
            rawVideos = listOf(show1Ep1, show2Ep1),
            filteredVideos = listOf(show1Ep1, show2Ep1),
            folders = listOf(FolderId("ms:Show1/S1"), FolderId("ms:Show2/S1")),
            effectiveSelectedFolder = null,
            totalCount = 2,
            hasMore = false,
        )
        val folderMediaRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(MediaPermissionState())
            every { observeIsSyncing() } returns MutableStateFlow(false)
            every { observeVideos() } returns MutableStateFlow(listOf(show1Ep1, show2Ep1))
            coEvery {
                getFiltered(
                    folder = FolderId("ms:Show1/S1"),
                    search = any(),
                    sort = any(),
                    limit = any(),
                    excludedFolders = any(),
                )
            } returns listOf(show1Ep1)
        }
        val feedUseCase = mockk<ObserveMediaFeedUseCase> {
            every { this@mockk.invoke(any()) } returns flowOf(allReady)
        }
        val vm = createLocalViewModel(feedUseCase = feedUseCase, mediaRepository = folderMediaRepo)

        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        val queue = vm.playbackQueueFor(FolderId("ms:Show1/S1"))
        assertEquals(listOf("s1e1.mkv"), queue.map { it.displayName })
        collectJob.cancel()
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
    fun historyViewModel_filtersRevokedMediaStoreEntries() = runTest(testDispatcher) {
        val streamUri = TestUri("https://example.com/live.m3u8")
        val mediaStoreUri = TestUri("content://media/external/video/media/7")
        historyRepo.saveProgress(streamUri, positionMs = 0L, durationMs = 0L, title = "Live")
        historyRepo.saveProgress(mediaStoreUri, positionMs = 5_000L, durationMs = 20_000L, title = "Movie")

        val deniedRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(MediaPermissionState())
            every { observeVideos() } returns MutableStateFlow(emptyList())
        }
        val vm = createHistoryViewModel(mediaRepository = deniedRepo)

        val visible = mutableListOf<List<PlaybackProgress>>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.accessibleHistory.collect { visible.add(it) }
        }
        advanceUntilIdle()

        assertEquals(listOf(streamUri.toString()), visible.last().map { it.uriString })
        job.cancel()
    }
}
