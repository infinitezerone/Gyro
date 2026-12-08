package dev.gyro.feature.search

import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.UserSettings
import dev.gyro.core.navigation.SearchScope
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    // UnconfinedTestDispatcher mirrors Dispatchers.Main.immediate so init/Eagerly StateFlows run synchronously.
    private val immediateDispatcher = UnconfinedTestDispatcher()

    private lateinit var permissionFlow: MutableStateFlow<MediaPermissionState>
    private lateinit var settingsFlow: MutableStateFlow<UserSettings>
    private lateinit var capturedQueries: MutableList<MediaFeedQuery>
    private lateinit var mediaRepository: MediaRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var observeMediaFeedUseCase: ObserveMediaFeedUseCase
    private lateinit var favoritesRepository: FavoritesRepository
    private lateinit var remoteSourceRepository: RemoteSourceRepository
    private lateinit var playbackHistoryRepository: PlaybackHistoryRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(immediateDispatcher)
        permissionFlow = MutableStateFlow(MediaPermissionState())
        settingsFlow = MutableStateFlow(UserSettings())
        capturedQueries = mutableListOf()

        mediaRepository = mockk(relaxed = true) {
            every { mediaPermission } returns permissionFlow
        }
        settingsRepository = mockk(relaxed = true) {
            every { settings } returns settingsFlow
        }
        observeMediaFeedUseCase = mockk {
            every { this@mockk.invoke(any()) } answers {
                val queryFlow = firstArg<kotlinx.coroutines.flow.Flow<MediaFeedQuery>>()
                kotlinx.coroutines.flow.flow {
                    queryFlow.collect { q ->
                        capturedQueries += q
                        emit(MediaFeedState.Ready())
                    }
                }
            }
        }
        favoritesRepository = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        remoteSourceRepository = mockk(relaxed = true) {
            every { observeSources() } returns flowOf(emptyList())
        }
        playbackHistoryRepository = mockk(relaxed = true) {
            every { recentHistory } returns flowOf(emptyList())
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(scope: SearchScope): SearchViewModel = SearchViewModel(
        observeMediaFeedUseCase = observeMediaFeedUseCase,
        getPlaybackQueueUseCase = GetPlaybackQueueUseCase(mediaRepository, settingsRepository),
        mediaItemActions = ManageMediaItemActionsUseCase(mediaRepository, favoritesRepository),
        mediaRepository = mediaRepository,
        settingsRepository = settingsRepository,
        favoritesRepository = favoritesRepository,
        remoteSourceRepository = remoteSourceRepository,
        playbackHistoryRepository = playbackHistoryRepository,
        initialFolder = null,
        scope = scope,
    )

    @Test
    fun localScope_initializesWithoutNpe_andSyncsRecentSearchesAndPermissionReset() = runTest(immediateDispatcher) {
        val vm = createViewModel(SearchScope.LOCAL)

        vm.loadMore()
        assertEquals(2, capturedQueries.last().loadedPages)

        settingsFlow.value = UserSettings(recentSearchQueries = listOf("anime", "4k"))
        assertEquals(listOf("anime", "4k"), vm.uiState.first().recentSearches)
        assertTrue(vm.uiState.first().results is SearchResults.Local)

        permissionFlow.value = MediaPermissionState(
            snapshot = MediaPermissionSnapshot(granted = true, isPartial = true),
            isPermanentlyDenied = false,
        )
        assertEquals(1, capturedQueries.last().loadedPages)
    }

    @Test
    fun networkScope_matchesRemoteSourcesByHostAndName() = runTest(immediateDispatcher) {
        remoteSourceRepository = mockk(relaxed = true) {
            every { observeSources() } returns flowOf(
                listOf(
                    remoteSource(id = "nas", name = "NAS Movies", host = "192.168.1.9"),
                    remoteSource(id = "webdav", name = "Cloud", host = "dav.example.com"),
                ),
            )
        }
        val vm = createViewModel(SearchScope.NETWORK)

        vm.onQueryChange("example")
        val results = vm.uiState.first().results as SearchResults.Network

        assertEquals(listOf("webdav"), results.sources.map { it.id })
        assertTrue(results.streams.isEmpty())
    }

    @Test
    fun networkScope_matchesRecordedStreamsByTitleOrUrl() = runTest(immediateDispatcher) {
        playbackHistoryRepository = mockk(relaxed = true) {
            every { recentHistory } returns flowOf(
                listOf(
                    stream(uri = "https://cdn.example.com/live/cctv1.m3u8", title = "CCTV 1"),
                    stream(uri = "https://cdn.example.com/vod/movie.mp4", title = "Movie"),
                ),
            )
        }
        val vm = createViewModel(SearchScope.NETWORK)

        vm.onQueryChange("cctv")
        val results = vm.uiState.first().results as SearchResults.Network

        assertEquals(listOf("CCTV 1"), results.streams.map { it.title })
    }

    @Test
    fun playlistScope_matchesFavoriteNodesByTitleAndKeepsChildCounts() = runTest(immediateDispatcher) {
        val folder = FavoriteNode(
            id = "folder1",
            parentId = null,
            isFolder = true,
            title = "Anime Collection",
            createdAtEpochMs = 1L,
        )
        val item = FavoriteNode(
            id = "item1",
            parentId = "folder1",
            isFolder = false,
            title = "Episode 01",
            targetUri = "content://media/1",
            createdAtEpochMs = 2L,
        )
        favoritesRepository = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(listOf(folder, item))
        }
        val vm = createViewModel(SearchScope.PLAYLIST)

        vm.onQueryChange("anime")
        val results = vm.uiState.first().results as SearchResults.Playlist

        assertEquals(listOf("folder1"), results.nodes.map { it.id })
        assertEquals(1, results.childCounts["folder1"])
        // 命中项之外的全树节点仍保留，供播放队列构造同级兄弟。
        assertEquals(2, results.allNodes.size)
    }

    @Test
    fun blankQuery_yieldsNoResultsInEveryScope() = runTest(immediateDispatcher) {
        remoteSourceRepository = mockk(relaxed = true) {
            every { observeSources() } returns flowOf(
                listOf(remoteSource(id = "nas", name = "NAS", host = "192.168.1.9")),
            )
        }
        val networkVm = createViewModel(SearchScope.NETWORK)
        val network = networkVm.uiState.first().results as SearchResults.Network
        assertTrue(network.sources.isEmpty() && network.streams.isEmpty())

        val playlistVm = createViewModel(SearchScope.PLAYLIST)
        val playlist = playlistVm.uiState.first().results as SearchResults.Playlist
        assertTrue(playlist.nodes.isEmpty())
    }

    private fun remoteSource(id: String, name: String, host: String) = RemoteSource(
        id = id,
        type = RemoteSourceType.SMB,
        name = name,
        host = host,
        port = 445,
    )

    private fun stream(uri: String, title: String) = PlaybackProgress(
        uriString = uri,
        positionMs = 0L,
        durationMs = 0L,
        lastPlayedTimestamp = 1L,
        title = title,
    )
}
