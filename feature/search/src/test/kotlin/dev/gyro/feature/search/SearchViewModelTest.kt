package dev.gyro.feature.search

import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.SearchScope
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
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
    private lateinit var downloadRepository: DownloadRepository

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
            every { this@mockk.invoke(any(), any()) } answers {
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
        downloadRepository = mockk(relaxed = true) {
            every { observeTasks() } returns flowOf(emptyList())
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
        downloadRepository = downloadRepository,
        initialFolder = null,
        scope = scope,
    )

    @Test
    fun localScope_initializesWithoutNpe_andSyncsRecentSearchesAndPermissionReset() = runTest(immediateDispatcher) {
        val vm = createViewModel(SearchScope.LOCAL)
        vm.submitSearch("anime")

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
    fun blankQuery_doesNotQueryMediaFeedUntilSubmitted() = runTest(immediateDispatcher) {
        val pendingFeed = MutableSharedFlow<MediaFeedState>()
        var invokeCount = 0
        observeMediaFeedUseCase = mockk {
            every { this@mockk.invoke(any(), any()) } answers {
                invokeCount++
                pendingFeed
            }
        }
        val vm = createViewModel(SearchScope.LOCAL)

        // Blank search screen must not subscribe to the media feed at all.
        assertEquals(0, invokeCount)
        val initialLocal = vm.uiState.first().results as SearchResults.Local
        assertTrue(initialLocal.mediaFeed is MediaFeedState.Loading)

        // While the new query's feed is still pending, UI stays Loading instead of flashing all videos.
        vm.submitSearch("anime")
        assertEquals(1, invokeCount)
        val pendingLocal = vm.uiState.first().results as SearchResults.Local
        assertEquals("anime", vm.uiState.first().query)
        assertTrue(pendingLocal.mediaFeed is MediaFeedState.Loading)

        pendingFeed.emit(MediaFeedState.Ready(totalCount = 1))
        val readyLocal = vm.uiState.first().results as SearchResults.Local
        assertEquals(1, (readyLocal.mediaFeed as MediaFeedState.Ready).totalCount)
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
        vm.submitSearch()
        val results = vm.uiState.first().results as SearchResults.Playlist

        assertEquals(listOf("folder1"), results.nodes.map { it.id })
        assertEquals(1, results.childCounts["folder1"])
        // Tree nodes outside the hits are still kept, for building sibling items of the playback queue.
        assertEquals(2, results.allNodes.size)
    }

    @Test
    fun draftQueryDoesNotFilterUntilSubmitted() = runTest(immediateDispatcher) {
        favoritesRepository = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(
                listOf(
                    FavoriteNode(
                        id = "folder1",
                        parentId = null,
                        isFolder = true,
                        title = "Anime Collection",
                        createdAtEpochMs = 1L,
                    ),
                ),
            )
        }
        val vm = createViewModel(SearchScope.PLAYLIST)

        vm.onQueryChange("anime")

        val draftState = vm.uiState.first()
        assertEquals("anime", vm.searchQueryState.text.toString())
        assertEquals("", draftState.query)
        assertTrue((draftState.results as SearchResults.Playlist).nodes.isEmpty())

        vm.submitSearch()

        val submittedState = vm.uiState.first()
        assertEquals("anime", submittedState.query)
        assertEquals(listOf("folder1"), (submittedState.results as SearchResults.Playlist).nodes.map { it.id })
    }

    @Test
    fun clearingDraftRevokesSubmittedQuery() = runTest(immediateDispatcher) {
        favoritesRepository = mockk(relaxed = true) {
            every { observeAll() } returns flowOf(
                listOf(
                    FavoriteNode(
                        id = "folder1",
                        parentId = null,
                        isFolder = true,
                        title = "Anime Collection",
                        createdAtEpochMs = 1L,
                    ),
                ),
            )
        }
        val vm = createViewModel(SearchScope.PLAYLIST)
        vm.onQueryChange("anime")
        vm.submitSearch()
        assertEquals(1, (vm.uiState.first().results as SearchResults.Playlist).nodes.size)

        vm.onQueryChange("")

        val cleared = vm.uiState.first()
        assertEquals("", cleared.query)
        assertTrue((cleared.results as SearchResults.Playlist).nodes.isEmpty())
    }

    @Test
    fun localScopeOnlySendsCommittedQueryToFeed() = runTest(immediateDispatcher) {
        val vm = createViewModel(SearchScope.LOCAL)
        permissionFlow.value = MediaPermissionState(
            snapshot = MediaPermissionSnapshot(granted = true, isPartial = false),
            isPermanentlyDenied = false,
        )
        vm.uiState.first()

        vm.onQueryChange("ani")
        assertTrue(capturedQueries.none { it.searchQuery == "ani" })

        vm.submitSearch()
        assertEquals("ani", capturedQueries.last().searchQuery)
    }

    @Test
    fun localScope_buildsResultFolderFacetsAndRetainsThemWhileNarrowed() = runTest(immediateDispatcher) {
        val sampleVideos = listOf(
            VideoMediaItem(
                id = 1L,
                uriString = "content://media/1",
                displayName = "ep1.mkv",
                durationMs = 1_000L,
                sizeBytes = 100L,
                width = 1920,
                height = 1080,
                dateModified = 10L,
                folderName = "Anime",
                folderKey = "ms:Anime",
            ),
            VideoMediaItem(
                id = 2L,
                uriString = "content://media/2",
                displayName = "ep2.mkv",
                durationMs = 1_000L,
                sizeBytes = 100L,
                width = 1920,
                height = 1080,
                dateModified = 20L,
                folderName = "Anime",
                folderKey = "ms:Anime",
            ),
            VideoMediaItem(
                id = 3L,
                uriString = "content://media/3",
                displayName = "movie.mkv",
                durationMs = 1_000L,
                sizeBytes = 100L,
                width = 1920,
                height = 1080,
                dateModified = 30L,
                folderName = "Movies",
                folderKey = "ms:Movies",
            ),
        )
        observeMediaFeedUseCase = mockk {
            every { this@mockk.invoke(any(), any()) } answers {
                val queryFlow = firstArg<kotlinx.coroutines.flow.Flow<MediaFeedQuery>>()
                kotlinx.coroutines.flow.flow {
                    queryFlow.collect { q ->
                        capturedQueries += q
                        val rows = if (q.selectedFolder == null) {
                            sampleVideos
                        } else {
                            sampleVideos.filter { it.typedFolderId == q.selectedFolder }
                        }
                        emit(MediaFeedState.Ready(filteredVideos = rows, totalCount = rows.size))
                    }
                }
            }
        }
        val vm = createViewModel(SearchScope.LOCAL)

        vm.submitSearch("ep")
        val globalLocal = vm.uiState.first().results as SearchResults.Local
        assertEquals(3, globalLocal.totalUnfilteredCount)
        assertEquals(
            listOf(
                SearchFolderFacet(FolderId("ms:Anime"), "Anime", 2),
                SearchFolderFacet(FolderId("ms:Movies"), "Movies", 1),
            ),
            globalLocal.resultFolderFacets,
        )

        vm.selectFolder(FolderId("ms:Anime"))
        val narrowedLocal = vm.uiState.first().results as SearchResults.Local
        assertEquals(FolderId("ms:Anime"), narrowedLocal.selectedFolder)
        assertEquals("Anime", narrowedLocal.selectedFolderName)
        assertEquals(2, narrowedLocal.resultFolderFacets.size)
        assertEquals(3, narrowedLocal.totalUnfilteredCount)
    }

    @Test
    fun blankQuery_yieldsNoResultsInPlaylistScope() = runTest(immediateDispatcher) {
        val playlistVm = createViewModel(SearchScope.PLAYLIST)
        val playlist = playlistVm.uiState.first().results as SearchResults.Playlist
        assertTrue(playlist.nodes.isEmpty())
    }

    @Test
    fun localScope_includesMatchingCompletedDownloadsWhenUnfiltered() = runTest(immediateDispatcher) {
        val matching = DownloadTask(
            id = "dl-1",
            sourceId = "src",
            sourceKind = DownloadSourceKind.WEBDAV,
            path = "/movies/Interstellar.mkv",
            totalBytes = 1000L,
            downloadedBytes = 1000L,
            status = DownloadStatus.COMPLETED,
            localPath = "/tmp/Interstellar.mkv",
            errorMessage = null,
            createdAtMs = 1L,
            updatedAtMs = 2L,
            completedAtMs = 2L,
        )
        val incomplete = matching.copy(id = "dl-2", status = DownloadStatus.DOWNLOADING, localPath = null)
        every { downloadRepository.observeTasks() } returns flowOf(listOf(matching, incomplete))

        val vm = createViewModel(SearchScope.LOCAL)
        vm.submitSearch("interstellar")
        val results = vm.uiState.first().results as SearchResults.Local
        assertEquals(listOf("dl-1"), results.matchingDownloads.map { it.id })

        vm.selectFolder(FolderId("ms:Movies"))
        val scopedResults = vm.uiState.first().results as SearchResults.Local
        assertTrue(scopedResults.matchingDownloads.isEmpty())
    }}
