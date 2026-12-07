package dev.gyro.feature.home

import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ManageMediaItemActionsUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.UserSettings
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FolderDetailAndSearchViewModelTest {

    // UnconfinedTestDispatcher mirrors Dispatchers.Main.immediate so init/Eagerly StateFlows run synchronously.
    private val immediateDispatcher = UnconfinedTestDispatcher()

    private lateinit var permissionFlow: MutableStateFlow<MediaPermissionState>
    private lateinit var settingsFlow: MutableStateFlow<UserSettings>
    private lateinit var capturedQueries: MutableList<MediaFeedQuery>
    private lateinit var mediaRepository: MediaRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var observeMediaFeedUseCase: ObserveMediaFeedUseCase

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
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun folderDetailViewModel_initializesWithoutNpe_andResetsPagesOnPermissionChange() = runTest(immediateDispatcher) {
        val customFolderRepo = mockk<CustomFolderRepository>(relaxed = true) {
            every { savedFolderUris } returns flowOf(emptySet())
        }
        val favoritesRepo = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val vm = FolderDetailViewModel(
            observeMediaFeedUseCase = observeMediaFeedUseCase,
            getPlaybackQueueUseCase = GetPlaybackQueueUseCase(mediaRepository, settingsRepository),
            mediaItemActions = ManageMediaItemActionsUseCase(mediaRepository, favoritesRepo),
            mediaRepository = mediaRepository,
            customFolderRepository = customFolderRepo,
            subtitleRepository = mockk<SubtitleRepository>(relaxed = true),
            favoritesRepository = favoritesRepo,
            settingsRepository = settingsRepository,
            folderId = FolderId("MiniBgm"),
        )

        vm.loadMore()
        assertEquals(2, capturedQueries.last().loadedPages)

        settingsFlow.value = UserSettings(hiddenFolders = setOf(FolderId("Secret")))
        assertEquals(setOf(FolderId("Secret")), capturedQueries.last().hiddenFolders)

        settingsFlow.value = UserSettings(
            folderDetailViewMode = UserSettings.VIEW_MODE_GRID,
            folderDetailSortOrder = dev.gyro.core.domain.model.VideoSortOrder.SIZE_DESC.name,
        )
        assertEquals(dev.gyro.feature.home.component.FolderViewMode.GRID, vm.uiState.value.viewMode)
        assertEquals(dev.gyro.core.domain.model.VideoSortOrder.SIZE_DESC, vm.uiState.value.sortOrder)
        assertEquals(dev.gyro.core.domain.model.VideoSortOrder.SIZE_DESC, capturedQueries.last().sortOrder)

        permissionFlow.value = MediaPermissionState(
            snapshot = MediaPermissionSnapshot(granted = true, isPartial = false),
            isPermanentlyDenied = false,
        )
        assertEquals(1, capturedQueries.last().loadedPages)
        assertEquals(FolderId("MiniBgm"), capturedQueries.last().selectedFolder)
    }

    @Test
    fun searchViewModel_initializesWithoutNpe_andSyncsRecentSearchesAndPermissionReset() = runTest(immediateDispatcher) {
        val searchFavorites = mockk<FavoritesRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(emptyList())
        }
        val vm = SearchViewModel(
            observeMediaFeedUseCase = observeMediaFeedUseCase,
            getPlaybackQueueUseCase = GetPlaybackQueueUseCase(mediaRepository, settingsRepository),
            mediaItemActions = ManageMediaItemActionsUseCase(mediaRepository, searchFavorites),
            mediaRepository = mediaRepository,
            settingsRepository = settingsRepository,
            favoritesRepository = searchFavorites,
            initialFolder = null,
        )

        vm.loadMore()
        assertEquals(2, capturedQueries.last().loadedPages)

        settingsFlow.value = UserSettings(recentSearchQueries = listOf("anime", "4k"))
        assertEquals(listOf("anime", "4k"), vm.uiState.first().recentSearches)

        permissionFlow.value = MediaPermissionState(
            snapshot = MediaPermissionSnapshot(granted = true, isPartial = true),
            isPermanentlyDenied = false,
        )
        assertEquals(1, capturedQueries.last().loadedPages)
    }
}
