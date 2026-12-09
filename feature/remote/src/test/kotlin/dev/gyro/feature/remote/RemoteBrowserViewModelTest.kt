package dev.gyro.feature.remote

import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.UserSettings
import io.mockk.coEvery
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
        coEvery { browseDirectory.invoke("nas-1", "") } returns listOf(
            RemoteFileEntry("root.mkv", "/root.mkv", false),
        )
        coEvery { browseDirectory.invoke("nas-1", "/slow") } coAnswers {
            slowGate.await()
            listOf(RemoteFileEntry("stale.mkv", "/slow/stale.mkv", false))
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

        // 进入慢目录后立刻面包屑跳回根目录：慢请求不应把 stale.mkv 写回当前列表
        vm.navigateTo("/slow")
        vm.navigateToBreadcrumb(0)
        slowGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), vm.state.value.pathStack)
        assertEquals(listOf("root.mkv"), vm.state.value.entries.map { it.name })

        // 删除该远程来源后自动触发 SourceDeleted 事件退出页面
        sourcesFlow.value = emptyList()
        advanceUntilIdle()
        assertTrue(events.contains(RemoteBrowserEvent.SourceDeleted))

        eventJob.cancel()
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
        coEvery { browseDirectory.invoke("nas-1", "") } coAnswers {
            fetchCount++
            listOf(
                RemoteFileEntry("small.mkv", "/small.mkv", false, sizeBytes = 100L),
                RemoteFileEntry("large.mkv", "/large.mkv", false, sizeBytes = 5_000L),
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
        coEvery { browseDirectory.invoke("nas-1", "") } returns listOf(
            RemoteFileEntry("anime-01.mkv", "/anime-01.mkv", false),
            RemoteFileEntry("movie.mkv", "/movie.mkv", false),
            RemoteFileEntry("Anime", "/Anime", true),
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
            favoritesRepository = favoritesRepository,
            settingsRepository = settingsRepository,
            sourceId = "nas-1",
            initialPath = null,
        )
        advanceUntilIdle()
        assertEquals(3, vm.state.value.filteredEntries.size)

        vm.onSearchQueryChange("anime")
        advanceUntilIdle()
        assertEquals("anime", vm.state.value.searchQuery)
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
