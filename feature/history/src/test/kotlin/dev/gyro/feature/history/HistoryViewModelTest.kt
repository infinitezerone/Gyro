package dev.gyro.feature.history

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var historyRepo: FakePlaybackHistoryRepository
    private lateinit var mediaRepo: MediaRepository
    private lateinit var customFolderRepo: CustomFolderRepository
    private lateinit var favoritesRepo: FavoritesRepository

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
        favoritesRepo = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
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
