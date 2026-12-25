package dev.gyro.feature.library

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.FolderViewMode
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalLibraryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var historyRepo: PlaybackHistoryRepository
    private lateinit var mediaRepo: MediaRepository
    private lateinit var customFolderRepo: CustomFolderRepository
    private lateinit var observeMediaFeedUseCase: ObserveMediaFeedUseCase
    private lateinit var defaultSettingsRepo: SettingsRepository
    private lateinit var m3uImportRepo: M3uImportRepository
    private lateinit var downloadRepo: DownloadRepository

    private fun createLocalViewModel(
        feedUseCase: ObserveMediaFeedUseCase = observeMediaFeedUseCase,
        mediaRepository: MediaRepository = mediaRepo,
        settingsRepository: SettingsRepository = defaultSettingsRepo,
        m3uImportRepository: M3uImportRepository = m3uImportRepo,
        downloadRepository: DownloadRepository = downloadRepo,
    ): LocalLibraryViewModel = LocalLibraryViewModel(
        observeMediaFeedUseCase = feedUseCase,
        getPlaybackQueueUseCase = GetPlaybackQueueUseCase(mediaRepository, settingsRepository),
        mediaRepository = mediaRepository,
        customFolderRepository = customFolderRepo,
        settingsRepository = settingsRepository,
        playbackHistoryRepository = historyRepo,
        m3uImportRepository = m3uImportRepository,
        downloadRepository = downloadRepository,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { TestUri(firstArg()) }
        historyRepo = mockk(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList<PlaybackProgress>())
        }
        downloadRepo = mockk(relaxed = true) {
            every { observeTasks() } returns flowOf(emptyList())
        }
        mediaRepo = mockk<MediaRepository>(relaxed = true) {
            every { mediaPermission } returns MutableStateFlow(MediaPermissionState())
        }
        customFolderRepo = mockk(relaxed = true) {
            every { savedFolderUris } returns flowOf(emptySet())
        }
        observeMediaFeedUseCase = mockk(relaxed = true) {
            every { this@mockk.invoke(any(), any()) } returns flowOf(MediaFeedState.Loading)
        }
        defaultSettingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns flowOf(UserSettings())
        }
        m3uImportRepo = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        Dispatchers.resetMain()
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
        }
        val localVm = createLocalViewModel(settingsRepository = settingsRepo)

        var latestLocalState: LocalLibraryUiState? = null
        val localJob = launch { localVm.uiState.collect { latestLocalState = it } }
        advanceUntilIdle()

        localVm.setLocalFolderViewMode(FolderViewMode.LIST)
        localVm.setLocalFolderSortOrder(FolderSortOrder.VIDEO_COUNT_DESC)
        advanceUntilIdle()

        assertEquals(FolderViewMode.LIST, latestLocalState?.localFolderViewMode)
        assertEquals(FolderSortOrder.VIDEO_COUNT_DESC, latestLocalState?.localFolderSortOrder)
        localJob.cancel()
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
            every { this@mockk.invoke(any(), any()) } returns flowOf(allReady)
        }
        val vm = createLocalViewModel(feedUseCase = feedUseCase, mediaRepository = folderMediaRepo)

        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        val queue = vm.playbackQueueFor(FolderId("ms:Show1/S1"))
        assertEquals(listOf("s1e1.mkv"), queue.map { it.displayName })
        collectJob.cancel()
    }
}
