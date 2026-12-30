package dev.gyro.feature.browser

import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.model.BrowserHistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
class BrowserHistoryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var repository: FakeBrowserHistoryRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        repository = FakeBrowserHistoryRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun searchDeleteAndClearEmitExpectedEntriesAndNotices() = runTest(testDispatcher) {
        repository.recordVisit("https://alpha.example/watch", "Alpha Video")
        repository.recordVisit("https://beta.example/live", "Beta Live")

        val vm = BrowserHistoryViewModel(repository)
        val snapshots = mutableListOf<List<BrowserHistoryEntry>>()
        val notices = mutableListOf<BrowserHistoryNotice>()
        val entriesJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.entries.collect { snapshots.add(it) }
        }
        val noticeJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.notices.collect { notices.add(it) }
        }

        advanceUntilIdle()
        assertEquals(2, snapshots.last().size)

        vm.setSearchQuery("alpha")
        advanceUntilIdle()
        assertEquals(listOf("https://alpha.example/watch"), snapshots.last().map { it.url })

        vm.setSearchQuery("")
        advanceUntilIdle()
        vm.deleteItem("https://alpha.example/watch")
        advanceUntilIdle()
        assertEquals(listOf("https://beta.example/live"), snapshots.last().map { it.url })

        vm.clearAll()
        advanceUntilIdle()
        assertTrue(snapshots.last().isEmpty())
        assertEquals(
            listOf(BrowserHistoryNotice.REMOVED, BrowserHistoryNotice.CLEARED),
            notices,
        )

        entriesJob.cancel()
        noticeJob.cancel()
    }

    private class FakeBrowserHistoryRepository : BrowserHistoryRepository {
        private val entries = MutableStateFlow<List<BrowserHistoryEntry>>(emptyList())

        override fun observeHistory(): Flow<List<BrowserHistoryEntry>> = entries

        override fun observeRecent(limit: Int): Flow<List<BrowserHistoryEntry>> =
            entries.map { it.take(limit) }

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
