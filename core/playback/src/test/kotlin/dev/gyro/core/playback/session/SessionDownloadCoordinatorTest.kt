package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.testing.rules.MockUriRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionDownloadCoordinatorTest {

    @get:Rule
    val mockUriRule = MockUriRule()

    private fun TestScope.unconfinedScope(): CoroutineScope =
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

    private class FakeDownloadRepository(initial: List<DownloadTask> = emptyList()) : DownloadRepository {
        val tasks = MutableStateFlow(initial)
        val pausedIds = mutableListOf<String>()
        val resumedIds = mutableListOf<String>()

        override fun observeTasks(): Flow<List<DownloadTask>> = tasks

        override suspend fun getTask(id: String): DownloadTask? = tasks.value.firstOrNull { it.id == id }

        override suspend fun enqueue(
            sourceId: String,
            sourceType: RemoteSourceType,
            path: String,
            totalBytes: Long,
        ): DownloadTask = error("unused")

        override suspend fun enqueueUrl(
            url: String,
            displayName: String,
            totalBytes: Long,
            headers: Map<String, String>,
        ): DownloadTask = error("unused")

        override suspend fun pause(id: String) {
            pausedIds.add(id)
            update(id) { it.copy(status = DownloadStatus.PAUSED) }
        }

        override suspend fun resume(id: String) {
            resumedIds.add(id)
            update(id) {
                if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED) {
                    it.copy(status = DownloadStatus.QUEUED)
                } else {
                    it
                }
            }
        }

        fun userResume(id: String) {
            update(id) { it.copy(status = DownloadStatus.QUEUED) }
        }

        fun addTask(task: DownloadTask) {
            tasks.value = tasks.value + task
        }

        fun statusOf(id: String): DownloadStatus = tasks.value.first { it.id == id }.status

        private fun update(id: String, transform: (DownloadTask) -> DownloadTask) {
            tasks.value = tasks.value.map { if (it.id == id) transform(it) else it }
        }

        override suspend fun remove(id: String) = Unit
        override suspend fun recoverInterrupted(): Int = 0
        override suspend fun requeueInterrupted(): Int = 0
        override suspend fun hasActiveDownloads(): Boolean = false
        override suspend fun runPending() = Unit
        override fun abortActive() = Unit
    }

    private fun task(id: String, url: String, status: DownloadStatus) = DownloadTask(
        id = id,
        sourceId = "",
        sourceKind = DownloadSourceKind.HTTP_URL,
        path = url,
        totalBytes = 100L,
        downloadedBytes = 0L,
        status = status,
        localPath = null,
        errorMessage = null,
        createdAtMs = 0L,
        updatedAtMs = 0L,
        completedAtMs = null,
    )

    @Test
    fun playingSameSource_pausesOnlyMatchingTask() = runTest {
        val repo = FakeDownloadRepository(
            listOf(
                task("a", "https://example.test/a.mp4", DownloadStatus.DOWNLOADING),
                task("b", "https://example.test/b.mp4", DownloadStatus.DOWNLOADING),
            ),
        )
        val active = MutableStateFlow(true)
        val uri = MutableStateFlow<Uri?>(Uri.parse("https://example.test/a.mp4"))
        SessionDownloadCoordinator(active, uri, repo, unconfinedScope()).start()

        advanceUntilIdle()

        assertEquals(listOf("a"), repo.pausedIds)
        assertEquals(DownloadStatus.PAUSED, repo.statusOf("a"))
        assertEquals(DownloadStatus.DOWNLOADING, repo.statusOf("b"))
    }

    @Test
    fun sessionEnd_resumesAutoPausedButNotManuallyPaused() = runTest {
        val repo = FakeDownloadRepository(
            listOf(
                task("a", "https://example.test/a.mp4", DownloadStatus.DOWNLOADING),
                task("manual", "https://example.test/manual.mp4", DownloadStatus.PAUSED),
            ),
        )
        val active = MutableStateFlow(true)
        val uri = MutableStateFlow<Uri?>(Uri.parse("https://example.test/a.mp4"))
        SessionDownloadCoordinator(active, uri, repo, unconfinedScope()).start()
        advanceUntilIdle()
        assertEquals(DownloadStatus.PAUSED, repo.statusOf("a"))

        active.value = false
        advanceUntilIdle()

        assertEquals(listOf("a"), repo.resumedIds)
        assertEquals(DownloadStatus.QUEUED, repo.statusOf("a"))
        assertEquals(DownloadStatus.PAUSED, repo.statusOf("manual"))
    }

    @Test
    fun switchingPlayback_resumesOldSourceAndPausesNewSource() = runTest {
        val repo = FakeDownloadRepository(
            listOf(
                task("a", "https://example.test/a.mp4", DownloadStatus.DOWNLOADING),
                task("b", "https://example.test/b.mp4", DownloadStatus.DOWNLOADING),
            ),
        )
        val active = MutableStateFlow(true)
        val uri = MutableStateFlow<Uri?>(Uri.parse("https://example.test/a.mp4"))
        SessionDownloadCoordinator(active, uri, repo, unconfinedScope()).start()
        advanceUntilIdle()

        uri.value = Uri.parse("https://example.test/b.mp4")
        advanceUntilIdle()

        assertEquals(listOf("a"), repo.resumedIds)
        assertEquals(listOf("a", "b"), repo.pausedIds)
        assertEquals(DownloadStatus.QUEUED, repo.statusOf("a"))
        assertEquals(DownloadStatus.PAUSED, repo.statusOf("b"))
    }

    @Test
    fun manualResumeDuringPlayback_isNotPausedAgainUntilPlaybackStops() = runTest {
        val repo = FakeDownloadRepository(
            listOf(task("a", "https://example.test/a.mp4", DownloadStatus.DOWNLOADING)),
        )
        val active = MutableStateFlow(true)
        val uri = MutableStateFlow<Uri?>(Uri.parse("https://example.test/a.mp4"))
        SessionDownloadCoordinator(active, uri, repo, unconfinedScope()).start()
        advanceUntilIdle()
        assertEquals(DownloadStatus.PAUSED, repo.statusOf("a"))

        repo.userResume("a")
        advanceUntilIdle()
        assertEquals(listOf("a"), repo.pausedIds)
        assertEquals(DownloadStatus.QUEUED, repo.statusOf("a"))

        active.value = false
        advanceUntilIdle()
        assertEquals(emptyList<String>(), repo.resumedIds)
        assertEquals(DownloadStatus.QUEUED, repo.statusOf("a"))
    }

    @Test
    fun newQueuedTaskForPlayingSource_isPausedUntilPlaybackStops() = runTest {
        val repo = FakeDownloadRepository()
        val active = MutableStateFlow(true)
        val uri = MutableStateFlow<Uri?>(Uri.parse("https://example.test/a.mp4"))
        SessionDownloadCoordinator(active, uri, repo, unconfinedScope()).start()
        advanceUntilIdle()

        repo.addTask(task("a", "https://example.test/a.mp4", DownloadStatus.QUEUED))
        advanceUntilIdle()
        assertEquals(DownloadStatus.PAUSED, repo.statusOf("a"))

        active.value = false
        advanceUntilIdle()
        assertEquals(listOf("a"), repo.resumedIds)
        assertEquals(DownloadStatus.QUEUED, repo.statusOf("a"))
    }
}
