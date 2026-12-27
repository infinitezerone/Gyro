package dev.gyro.feature.downloads

import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.util.TestNetworkMonitor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun task(
        id: String,
        status: DownloadStatus,
        createdAtMs: Long,
        completedAtMs: Long? = null,
    ) = DownloadTask(
        id = id,
        sourceId = "src",
        sourceKind = DownloadSourceKind.WEBDAV,
        path = "/$id.mkv",
        totalBytes = 100L,
        downloadedBytes = if (status == DownloadStatus.COMPLETED) 100L else 10L,
        status = status,
        localPath = if (status == DownloadStatus.COMPLETED) "/tmp/$id.mkv" else null,
        errorMessage = null,
        createdAtMs = createdAtMs,
        updatedAtMs = createdAtMs,
        completedAtMs = completedAtMs,
    )

    private fun fakeSettingsRepository(initial: UserSettings = UserSettings()): SettingsRepository =
        mockk(relaxed = true) {
            every { settings } returns flowOf(initial)
            every { currentSettings } returns initial
        }

    @Test
    fun state_sortsActiveByCreationAndCompletedNewestFirst_andRecoversOnce() = runTest(testDispatcher) {
        val repository = mockk<DownloadRepository>(relaxed = true)
        every { repository.observeTasks() } returns flowOf(
            listOf(
                task("done-old", DownloadStatus.COMPLETED, createdAtMs = 1L, completedAtMs = 10L),
                task("queued", DownloadStatus.QUEUED, createdAtMs = 20L),
                task("done-new", DownloadStatus.COMPLETED, createdAtMs = 2L, completedAtMs = 30L),
            )
        )
        val historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList())
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val viewModel = DownloadsViewModel(
            repository,
            historyRepository,
            favoritesRepository,
            fakeSettingsRepository(),
            TestNetworkMonitor(),
        )
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(listOf("queued"), viewModel.uiState.value.activeTasks.map { it.id })
        assertEquals(listOf("done-new", "done-old"), viewModel.uiState.value.completedTasks.map { it.id })
        coVerify(exactly = 1) { repository.recoverInterrupted() }
        job.cancel()
    }

    @Test
    fun actions_delegateToRepository() = runTest(testDispatcher) {
        val repository = mockk<DownloadRepository>(relaxed = true)
        every { repository.observeTasks() } returns flowOf(emptyList())
        val historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList())
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val viewModel = DownloadsViewModel(
            repository,
            historyRepository,
            favoritesRepository,
            fakeSettingsRepository(),
            TestNetworkMonitor(),
        )

        viewModel.pause("a")
        viewModel.resume("b")
        viewModel.remove("c")
        advanceUntilIdle()

        coVerify { repository.pause("a") }
        coVerify { repository.resume("b") }
        coVerify { repository.remove("c") }
    }

    @Test
    fun bulkActions_onlyTouchMatchingStatuses() = runTest(testDispatcher) {
        val repository = mockk<DownloadRepository>(relaxed = true)
        every { repository.observeTasks() } returns flowOf(
            listOf(
                task("running", DownloadStatus.DOWNLOADING, createdAtMs = 1L),
                task("queued", DownloadStatus.QUEUED, createdAtMs = 2L),
                task("paused", DownloadStatus.PAUSED, createdAtMs = 3L),
                task("failed", DownloadStatus.FAILED, createdAtMs = 4L),
                task("done", DownloadStatus.COMPLETED, createdAtMs = 5L, completedAtMs = 6L),
            )
        )
        val historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList())
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val viewModel = DownloadsViewModel(
            repository,
            historyRepository,
            favoritesRepository,
            fakeSettingsRepository(),
            TestNetworkMonitor(),
        )
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.pauseAll()
        viewModel.resumeAll()
        viewModel.removeCompleted()
        advanceUntilIdle()

        coVerify { repository.pause("running") }
        coVerify { repository.pause("queued") }
        coVerify(exactly = 0) { repository.pause("paused") }
        coVerify(exactly = 0) { repository.pause("failed") }
        coVerify(exactly = 0) { repository.pause("done") }

        coVerify { repository.resume("paused") }
        coVerify { repository.resume("failed") }
        coVerify(exactly = 0) { repository.resume("running") }
        coVerify(exactly = 0) { repository.resume("queued") }
        coVerify(exactly = 0) { repository.resume("done") }

        coVerify { repository.remove("done") }
        coVerify(exactly = 0) { repository.remove("running") }
        job.cancel()
    }

    @Test
    fun removeWatchedCompleted_onlyDeletesCompletedTasksMatchedAsWatched() = runTest(testDispatcher) {
        val watchedTask = task("watched", DownloadStatus.COMPLETED, createdAtMs = 1L, completedAtMs = 10L)
        val partialTask = task("partial", DownloadStatus.COMPLETED, createdAtMs = 2L, completedAtMs = 20L)
        val repository = mockk<DownloadRepository>(relaxed = true)
        every { repository.observeTasks() } returns flowOf(listOf(watchedTask, partialTask))
        val historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
            every { recentHistory } returns flowOf(
                listOf(
                    PlaybackProgress(
                        uriString = watchedTask.remoteUri,
                        positionMs = 98_000L,
                        durationMs = 100_000L,
                        lastPlayedTimestamp = 50L,
                    ),
                    PlaybackProgress(
                        uriString = partialTask.remoteUri,
                        positionMs = 25_000L,
                        durationMs = 100_000L,
                        lastPlayedTimestamp = 40L,
                    ),
                ),
            )
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val viewModel = DownloadsViewModel(
            repository,
            historyRepository,
            favoritesRepository,
            fakeSettingsRepository(),
            TestNetworkMonitor(),
        )
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(listOf("watched"), viewModel.uiState.value.watchedCompletedTasks.map { it.id })
        viewModel.removeWatchedCompleted()
        advanceUntilIdle()

        coVerify { repository.remove("watched") }
        coVerify(exactly = 0) { repository.remove("partial") }
        job.cancel()
    }

    @Test
    fun availableBytes_refreshesWhenCompletedDownloadsChange() = runTest(testDispatcher) {
        val tasksFlow = MutableStateFlow(emptyList<DownloadTask>())
        val repository = mockk<DownloadRepository>(relaxed = true)
        every { repository.observeTasks() } returns tasksFlow
        var freeSpace = 1_000L
        coEvery { repository.measureAvailableBytes() } answers { freeSpace }
        val historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList())
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val viewModel = DownloadsViewModel(
            repository,
            historyRepository,
            favoritesRepository,
            fakeSettingsRepository(),
            TestNetworkMonitor(),
        )
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.availableBytes.collect {} }
        advanceUntilIdle()
        assertEquals(1_000L, viewModel.availableBytes.value)

        // Speed/progress ticks on active tasks must not re-query StatFs.
        freeSpace = 2_000L
        tasksFlow.value = listOf(task("active", DownloadStatus.DOWNLOADING, createdAtMs = 1L))
        advanceUntilIdle()
        assertEquals(1_000L, viewModel.availableBytes.value)

        // Completing a task triggers a refresh off the main thread.
        tasksFlow.value = listOf(task("done", DownloadStatus.COMPLETED, createdAtMs = 1L, completedAtMs = 2L))
        advanceUntilIdle()
        assertEquals(2_000L, viewModel.availableBytes.value)
        job.cancel()
    }

    @Test
    fun downloadSettingsActions_delegateAndNotifyPolicyChange() = runTest(testDispatcher) {
        val repository = mockk<DownloadRepository>(relaxed = true)
        every { repository.observeTasks() } returns flowOf(emptyList())
        val historyRepository = mockk<PlaybackHistoryRepository>(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList())
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val settingsRepository = fakeSettingsRepository()
        val viewModel = DownloadsViewModel(
            repository,
            historyRepository,
            favoritesRepository,
            settingsRepository,
            TestNetworkMonitor(),
        )

        viewModel.setDownloadWifiOnly(true)
        viewModel.setDownloadAutoResume(false)
        viewModel.setDownloadMaxConcurrentTasks(2)
        viewModel.setDownloadSpeedLimitKbps(2048)
        advanceUntilIdle()

        coVerify { settingsRepository.setDownloadWifiOnly(true) }
        coVerify { settingsRepository.setDownloadAutoResume(false) }
        coVerify { settingsRepository.setDownloadMaxConcurrentTasks(2) }
        coVerify { settingsRepository.setDownloadSpeedLimitKbps(2048) }
        coVerify(exactly = 2) { repository.onDownloadPolicyChanged() }
    }
}

