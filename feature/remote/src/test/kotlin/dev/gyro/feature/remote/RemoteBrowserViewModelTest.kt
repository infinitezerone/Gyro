package dev.gyro.feature.remote

import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.Page
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteBrowserViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val sampleSource = RemoteSource(
        id = "nas-1",
        type = RemoteSourceType.WEBDAV,
        name = "NAS",
        host = "192.168.1.10",
        port = 5005,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `navigating cancels stale slow browse request and emits SourceDeleted when source removed`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow(listOf(sampleSource))
        val sourceRepo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = sourcesFlow.value.firstOrNull { it.id == id }
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val slowGate = CompletableDeferred<Unit>()
        val browseDirectory = mockk<BrowseRemoteDirectoryUseCase>()
        coEvery { browseDirectory.peek(any(), any()) } returns null
        coEvery { browseDirectory.page("nas-1", "", 0, 200) } returns Page(
            items = listOf(RemoteFileEntry("root.mkv", "/root.mkv", false)),
            nextOffset = null,
            totalCount = 1,
        )
        coEvery { browseDirectory.page("nas-1", "/slow", 0, 200) } coAnswers {
            slowGate.await()
            Page(
                items = listOf(RemoteFileEntry("stale.mkv", "/slow/stale.mkv", false)),
                nextOffset = null,
                totalCount = 1,
            )
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns flowOf(UserSettings())
        }

        val vm = RemoteBrowserViewModel(
            browseDirectory = browseDirectory,
            remoteSourceRepository = sourceRepo,
            downloadRepository = mockk<DownloadRepository>(relaxed = true),
            favoritesRepository = favoritesRepository,
            settingsRepository = settingsRepository,
            sourceId = "nas-1",
            initialPath = null,
        )

        val events = mutableListOf<RemoteBrowserEvent>()
        val eventJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events += it }
        }

        advanceUntilIdle()
        assertEquals(listOf("root.mkv"), vm.state.value.entries.map { it.name })

        // After entering a slow directory, immediately jump back to root via breadcrumb: the slow request must not write stale.mkv back into the current list
        vm.navigateTo("/slow")
        vm.navigateToBreadcrumb(0)
        slowGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), vm.state.value.pathStack)
        assertEquals(listOf("root.mkv"), vm.state.value.entries.map { it.name })

        // Deleting this remote source triggers SourceDeleted automatically and exits the page
        sourcesFlow.value = emptyList()
        advanceUntilIdle()
        assertTrue(events.contains(RemoteBrowserEvent.SourceDeleted))

        eventJob.cancel()
    }

    @Test
    fun `loadMore appends the next page and stops at the last one`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow(listOf(sampleSource))
        val sourceRepo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = sourcesFlow.value.firstOrNull { it.id == id }
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val browseDirectory = mockk<BrowseRemoteDirectoryUseCase>()
        coEvery { browseDirectory.peek(any(), any()) } returns null
        coEvery { browseDirectory.page("nas-1", "", 0, 200) } returns Page(
            items = listOf(RemoteFileEntry("a.mkv", "/a.mkv", false)),
            nextOffset = 1,
            totalCount = 2,
        )
        coEvery { browseDirectory.page("nas-1", "", 1, 200) } returns Page(
            items = listOf(RemoteFileEntry("b.mkv", "/b.mkv", false)),
            nextOffset = null,
            totalCount = 2,
        )
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns flowOf(UserSettings())
        }

        val vm = RemoteBrowserViewModel(
            browseDirectory = browseDirectory,
            remoteSourceRepository = sourceRepo,
            downloadRepository = mockk<DownloadRepository>(relaxed = true),
            favoritesRepository = favoritesRepository,
            settingsRepository = settingsRepository,
            sourceId = "nas-1",
            initialPath = null,
        )
        advanceUntilIdle()

        assertEquals(listOf("a.mkv"), vm.state.value.entries.map { it.name })
        assertEquals(1, vm.state.value.nextOffset)

        vm.loadMore()
        advanceUntilIdle()

        assertEquals(listOf("a.mkv", "b.mkv"), vm.state.value.entries.map { it.name })
        assertNull(vm.state.value.nextOffset)

        // Triggering loadMore when there is no more must not re-request or append again
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("a.mkv", "b.mkv"), vm.state.value.entries.map { it.name })
    }

    @Test
    fun `sortOrder persists via SettingsRepository and re-sorts entries without refetching`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow(listOf(sampleSource))
        val sourceRepo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = sourcesFlow.value.firstOrNull { it.id == id }
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        var fetchCount = 0
        val browseDirectory = mockk<BrowseRemoteDirectoryUseCase>()
        coEvery { browseDirectory.peek(any(), any()) } returns null
        coEvery { browseDirectory.page("nas-1", "", 0, 200) } coAnswers {
            fetchCount++
            Page(
                items = listOf(
                    RemoteFileEntry("small.mkv", "/small.mkv", false, sizeBytes = 100L),
                    RemoteFileEntry("large.mkv", "/large.mkv", false, sizeBytes = 5_000L),
                ),
                nextOffset = null,
                totalCount = 2,
            )
        }
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val settingsFlow = MutableStateFlow(
            UserSettings(remoteBrowserSortOrder = RemoteSortOrder.SIZE_DESC.toSettingsValue()),
        )
        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns settingsFlow
            every { currentSettings } answers { settingsFlow.value }
            coEvery { setRemoteBrowserSortOrder(any()) } coAnswers {
                settingsFlow.value = settingsFlow.value.copy(remoteBrowserSortOrder = firstArg())
                settingsFlow.value
            }
        }

        val vm = RemoteBrowserViewModel(
            browseDirectory = browseDirectory,
            remoteSourceRepository = sourceRepo,
            downloadRepository = mockk<DownloadRepository>(relaxed = true),
            favoritesRepository = favoritesRepository,
            settingsRepository = settingsRepository,
            sourceId = "nas-1",
            initialPath = null,
        )
        advanceUntilIdle()

        assertEquals(RemoteSortOrder.SIZE_DESC, vm.state.value.sortOrder)
        assertEquals(listOf("large.mkv", "small.mkv"), vm.state.value.entries.map { it.name })
        assertEquals(1, fetchCount)

        vm.setSortOrder(RemoteSortOrder.SIZE_ASC)
        advanceUntilIdle()

        assertEquals(RemoteSortOrder.SIZE_ASC, vm.state.value.sortOrder)
        assertEquals(listOf("small.mkv", "large.mkv"), vm.state.value.entries.map { it.name })
        assertEquals(1, fetchCount)
    }

    @Test
    fun `enqueueDownload delegates stable reference and emits queued event`() = runTest(testDispatcher) {
        val sourceRepo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = flowOf(listOf(sampleSource))
            override suspend fun getSource(id: String): RemoteSource? = sampleSource
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val browseDirectory = mockk<BrowseRemoteDirectoryUseCase>()
        coEvery { browseDirectory.peek(any(), any()) } returns null
        coEvery { browseDirectory.page("nas-1", "", 0, 200) } returns Page(
            items = emptyList(),
            nextOffset = null,
            totalCount = 0,
        )
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns flowOf(UserSettings())
        }
        val downloadRepository = mockk<DownloadRepository>(relaxed = true)
        val vm = RemoteBrowserViewModel(
            browseDirectory = browseDirectory,
            remoteSourceRepository = sourceRepo,
            downloadRepository = downloadRepository,
            favoritesRepository = favoritesRepository,
            settingsRepository = settingsRepository,
            sourceId = "nas-1",
            initialPath = null,
        )
        val events = mutableListOf<RemoteBrowserEvent>()
        val eventJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events += it }
        }
        advanceUntilIdle()

        vm.enqueueDownload(RemoteFileEntry("a.mkv", "/dir/a.mkv", false, sizeBytes = 42L))
        advanceUntilIdle()

        coVerify { downloadRepository.enqueue("nas-1", RemoteSourceType.WEBDAV, "/dir/a.mkv", 42L) }
        assertTrue(events.contains(RemoteBrowserEvent.DownloadQueued))
        eventJob.cancel()
    }

    @Test
    fun `search filters entries only after submit and clearing draft revokes it`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow(listOf(sampleSource))
        val sourceRepo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = sourcesFlow.value.firstOrNull { it.id == id }
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val browseDirectory = mockk<BrowseRemoteDirectoryUseCase>()
        coEvery { browseDirectory.peek(any(), any()) } returns null
        coEvery { browseDirectory.page("nas-1", "", 0, 200) } returns Page(
            items = listOf(
                RemoteFileEntry("anime-01.mkv", "/anime-01.mkv", false),
                RemoteFileEntry("movie.mkv", "/movie.mkv", false),
                RemoteFileEntry("Anime", "/Anime", true),
            ),
            nextOffset = null,
            totalCount = 3,
        )
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val settingsFlow = MutableStateFlow(UserSettings())
        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns settingsFlow
            every { currentSettings } answers { settingsFlow.value }
        }

        val vm = RemoteBrowserViewModel(
            browseDirectory = browseDirectory,
            remoteSourceRepository = sourceRepo,
            downloadRepository = mockk<DownloadRepository>(relaxed = true),
            favoritesRepository = favoritesRepository,
            settingsRepository = settingsRepository,
            sourceId = "nas-1",
            initialPath = null,
        )
        advanceUntilIdle()
        assertEquals(3, vm.state.value.filteredEntries.size)

        vm.onSearchQueryChange("anime")
        advanceUntilIdle()
        assertEquals("anime", vm.searchQueryState.text.toString())
        assertEquals("", vm.state.value.committedSearchQuery)
        assertEquals(3, vm.state.value.filteredEntries.size)

        vm.submitSearch()
        advanceUntilIdle()
        assertEquals("anime", vm.state.value.committedSearchQuery)
        assertEquals(setOf("anime-01.mkv", "Anime"), vm.state.value.filteredEntries.map { it.name }.toSet())

        vm.onSearchQueryChange("")
        advanceUntilIdle()
        assertEquals("", vm.state.value.committedSearchQuery)
        assertEquals(3, vm.state.value.filteredEntries.size)
    }
}
