package dev.gyro.feature.library

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.extractLocalM3uUri
import dev.gyro.core.model.isLocalM3uFolderId
import dev.gyro.core.model.localM3uFolderId
import dev.gyro.core.testing.rules.MockUriRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalLibraryM3uTest {

    @get:Rule
    val mockUriRule = MockUriRule()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        m3uRepo: M3uImportRepository,
        favoritesRepo: FavoritesRepository = mockk(relaxed = true),
    ): LocalLibraryViewModel {
        val mediaRepo = mockk<MediaRepository>(relaxed = true)
        every { mediaRepo.mediaPermission } returns MutableStateFlow(MediaPermissionState())
        every { mediaRepo.observeIsSyncing() } returns MutableStateFlow(false)
        every { mediaRepo.observeVideos() } returns MutableStateFlow(emptyList())

        val customFolderRepo = mockk<CustomFolderRepository>(relaxed = true)
        every { customFolderRepo.savedFolderUris } returns flowOf(emptySet())

        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.settings } returns MutableStateFlow(UserSettings())

        val historyRepo = mockk<PlaybackHistoryRepository>(relaxed = true)

        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        every { downloadRepo.observeTasks() } returns flowOf(emptyList())

        return LocalLibraryViewModel(
            observeMediaFeedUseCase = ObserveMediaFeedUseCase(mediaRepo, customFolderRepo, historyRepo),
            getPlaybackQueueUseCase = GetPlaybackQueueUseCase(mediaRepo, settingsRepo),
            mediaRepository = mediaRepo,
            customFolderRepository = customFolderRepo,
            settingsRepository = settingsRepo,
            playbackHistoryRepository = historyRepo,
            m3uImportRepository = m3uRepo,
            downloadRepository = downloadRepo,
            favoritesRepository = favoritesRepo,
        )
    }

    @Test
    fun localM3uFolderIdRoundTripsUri() {
        val uri = "content://media/external/file/7234"
        val folderId = localM3uFolderId(uri)
        assertTrue(isLocalM3uFolderId(folderId))
        assertEquals(uri, extractLocalM3uUri(folderId))
        assertEquals(null, extractLocalM3uUri("regular-folder-id"))
    }

    @Test
    fun openImportAndDeleteLocalM3uWorkFromLocalLibraryViewModel() = runTest {
        val sampleFile = LocalM3uFile(
            uriString = "content://media/external/file/7234",
            displayName = "gyro_test.m3u",
            folderName = "Download",
            sizeBytes = 588L,
            dateModified = 1700000000L,
            itemCount = 2,
        )
        val m3uBody = """
            #EXTM3U
            #EXTVLCOPT:http-user-agent=GyroTest/1.0
            #EXTINF:-1,Stream A
            https://example.com/a.mp4
            #EXTINF:-1,Stream B
            https://example.com/b.mp4
        """.trimIndent()
        var currentFiles = listOf(sampleFile)
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("gyro_test", M3uPlaylistParser.parse(m3uBody))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                loadFromUri(TestUri(url))

            override suspend fun scanLocalM3uFiles() = currentFiles

            override suspend fun deleteLocalM3uFile(uri: Uri): MediaDeleteResult {
                currentFiles = currentFiles.filterNot { it.uriString == uri.toString() }
                return MediaDeleteResult.Deleted
            }
        }
        val favRepo = mockk<FavoritesRepository>(relaxed = true)
        coEvery { favRepo.createFolder(null, "gyro_test") } returns FavoriteNode(
            id = "folder-1",
            parentId = null,
            isFolder = true,
            title = "gyro_test",
            targetUri = "",
            createdAtEpochMs = 1L,
        )
        coEvery { favRepo.addItems("folder-1", any()) } returns 2

        val vm = createViewModel(m3uRepo, favRepo)
        assertEquals(listOf(sampleFile), vm.localM3uFiles.value)

        var playedList: List<VideoMediaItem> = emptyList()
        var playedHeaders: Map<String, String> = emptyMap()
        vm.openLocalM3u(
            file = sampleFile,
            onPlayPlaylist = { _, list, headers ->
                playedList = list
                playedHeaders = headers
            },
            onPlaySingle = { error("Unexpected single fallback") },
            onError = { error("Unexpected error") },
        )
        assertEquals(2, playedList.size)
        assertEquals("GyroTest/1.0", playedHeaders["User-Agent"])

        var importedTitle = ""
        var importedCount = 0
        vm.importLocalM3uToCollection(
            file = sampleFile,
            onResult = { title, count ->
                importedTitle = title
                importedCount = count
            },
            onError = { error("Unexpected import error") },
        )
        assertEquals("gyro_test", importedTitle)
        assertEquals(2, importedCount)
        coVerify { favRepo.addItems("folder-1", any()) }

        val deleteResult = vm.deleteLocalM3uFile(sampleFile)
        assertEquals(MediaDeleteResult.Deleted, deleteResult)
        assertTrue(vm.localM3uFiles.value.isEmpty())
    }

    @Test
    fun initExposesCachedLocalPlaylistsBeforeRescanCompletes() = runTest {
        val cachedFile = LocalM3uFile(
            uriString = "content://media/external/file/99",
            displayName = "cached.m3u",
            folderName = "Download",
            sizeBytes = 128L,
            dateModified = 2_000L,
            itemCount = 3,
        )
        val m3uRepo = mockk<M3uImportRepository>(relaxed = true)
        every { m3uRepo.observeLocalM3uFiles() } returns flowOf(listOf(cachedFile))
        coEvery { m3uRepo.scanLocalM3uFiles() } coAnswers {
            kotlinx.coroutines.CompletableDeferred<List<LocalM3uFile>>().await()
        }

        val mediaRepo = mockk<MediaRepository>(relaxed = true)
        every { mediaRepo.mediaPermission } returns MutableStateFlow(MediaPermissionState())
        val customFolderRepo = mockk<CustomFolderRepository>(relaxed = true)
        every { customFolderRepo.savedFolderUris } returns flowOf(emptySet())
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.settings } returns flowOf(UserSettings())
        val historyRepo = mockk<PlaybackHistoryRepository>(relaxed = true)
        every { historyRepo.recentHistory } returns flowOf(emptyList())
        val downloadRepo = mockk<DownloadRepository>(relaxed = true)
        every { downloadRepo.observeTasks() } returns flowOf(emptyList())

        val vm = LocalLibraryViewModel(
            observeMediaFeedUseCase = mockk(relaxed = true),
            getPlaybackQueueUseCase = mockk(relaxed = true),
            mediaRepository = mediaRepo,
            customFolderRepository = customFolderRepo,
            settingsRepository = settingsRepo,
            playbackHistoryRepository = historyRepo,
            m3uImportRepository = m3uRepo,
            downloadRepository = downloadRepo,
        )
        assertEquals(listOf(cachedFile), vm.localM3uFiles.value)
    }
}
