package dev.gyro.feature.history

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.testing.repository.FakePlaybackHistoryRepository
import dev.gyro.core.testing.rules.MockUriRule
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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

    @get:Rule
    val mockUri = MockUriRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var historyRepo: FakePlaybackHistoryRepository
    private lateinit var browserHistoryRepo: FakeBrowserHistoryRepository
    private lateinit var mediaRepo: MediaRepository
    private lateinit var customFolderRepo: CustomFolderRepository
    private lateinit var favoritesRepo: FavoritesRepository
    private lateinit var downloadRepo: DownloadRepository



    private fun createHistoryViewModel(
        mediaRepository: MediaRepository = mediaRepo,
        favoritesRepository: FavoritesRepository = favoritesRepo,
        downloadRepository: DownloadRepository = downloadRepo,
    ): HistoryViewModel = HistoryViewModel(
        playbackHistoryRepository = historyRepo,
        browserHistoryRepository = browserHistoryRepo,
        mediaRepository = mediaRepository,
        customFolderRepository = customFolderRepo,
        favoritesRepository = favoritesRepository,
        downloadRepository = downloadRepository,
        mediaItemActions = ManageMediaItemActionsUseCase(mediaRepository, favoritesRepository),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        historyRepo = FakePlaybackHistoryRepository()
        browserHistoryRepo = FakeBrowserHistoryRepository()
        mediaRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(MediaPermissionState())
        }
        customFolderRepo = mockk(relaxed = true) {
            every { savedFolderUris } returns flowOf(emptySet())
        }
        favoritesRepo = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        downloadRepo = mockk(relaxed = true) {
            every { observeTasks() } returns flowOf(emptyList())
        }
    }

    @After
    fun tearDown() {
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

        val vm = createHistoryViewModel()
        val snapshots = mutableListOf<List<PlaybackProgress>>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.recentHistory.collect { snapshots.add(it) }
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
    fun deletePlaybackRecord_removesEntryFromHistory() = runTest(testDispatcher) {
        val streamUri = TestUri("https://example.com/live/stream.m3u8")
        historyRepo.saveProgress(streamUri, positionMs = 0L, durationMs = 0L, title = "HLS Stream")

        val vm = createHistoryViewModel()
        val notices = mutableListOf<HistoryUiEvent>()
        val eventJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices.add(it) }
        }
        vm.deletePlaybackRecord(streamUri)
        advanceUntilIdle()

        assertNull(historyRepo.getProgress(streamUri))
        assertEquals(listOf(HistoryUiEvent.Notice(HistoryNotice.PLAYBACK_REMOVED)), notices)
        eventJob.cancel()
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

    @Test
    fun browserHistory_searchDeleteAndClearWorkIndependently() = runTest(testDispatcher) {
        browserHistoryRepo.recordVisit("https://alpha.example/watch", "Alpha Video")
        browserHistoryRepo.recordVisit("https://beta.example/live", "Beta Live")

        val vm = createHistoryViewModel()
        val snapshots = mutableListOf<List<BrowserHistoryEntry>>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.browserHistory.collect { snapshots.add(it) }
        }
        advanceUntilIdle()
        assertEquals(2, snapshots.last().size)

        vm.setBrowserSearchQuery("alpha")
        advanceUntilIdle()
        assertEquals(listOf("https://alpha.example/watch"), snapshots.last().map { it.url })

        vm.setBrowserSearchQuery("")
        advanceUntilIdle()
        vm.deleteBrowserHistoryItem("https://alpha.example/watch")
        advanceUntilIdle()
        assertEquals(listOf("https://beta.example/live"), snapshots.last().map { it.url })

        vm.clearBrowserHistory()
        advanceUntilIdle()
        assertTrue(snapshots.last().isEmpty())
        job.cancel()
    }

    private class FakeBrowserHistoryRepository : BrowserHistoryRepository {
        private val entries = MutableStateFlow<List<BrowserHistoryEntry>>(emptyList())

        override fun observeHistory(): Flow<List<BrowserHistoryEntry>> = entries

        override fun searchHistory(query: String): Flow<List<BrowserHistoryEntry>> =
            entries.map { list ->
                list.filter {
                    it.title.contains(query, ignoreCase = true) ||
                        it.url.contains(query, ignoreCase = true) ||
                        it.host.contains(query, ignoreCase = true)
                }
            }

        override suspend fun recordVisit(url: String, title: String) {
            val host = url.substringAfter("://").substringBefore('/').lowercase()
            val entry = BrowserHistoryEntry(url = url, title = title, host = host, visitedAtMs = 1_000L)
            entries.value = listOf(entry) + entries.value.filterNot { it.url == url }
        }

        override suspend fun deleteByUrl(url: String) {
            entries.value = entries.value.filterNot { it.url == url }
        }

        override suspend fun clearAll() {
            entries.value = emptyList()
        }
    }
}
