package dev.gyro.feature.playlist

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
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
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesViewModelLocalM3uTest {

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

    private fun makeFavoritesRepo(): FavoritesRepository {
        val repo = mockk<FavoritesRepository>(relaxed = true)
        every { repo.observeChildren(any()) } returns flowOf(emptyList())
        every { repo.observeAll() } returns flowOf(emptyList())
        every { repo.observeOverview() } returns flowOf(FavoritesOverview(0, 0))
        return repo
    }

    private fun makeSettingsRepo(): SettingsRepository {
        val repo = mockk<SettingsRepository>()
        every { repo.settings } returns MutableStateFlow(UserSettings())
        every { repo.currentSettings } returns UserSettings()
        return repo
    }

    @Test
    fun refreshLocalM3uFilesPopulatesStateAndOpenExpandsPlaylist() {
        val sampleFile = LocalM3uFile(
            uriString = "content://media/external/file/7234",
            displayName = "gyro_test.m3u",
            folderName = "Download",
            sizeBytes = 588L,
            dateModified = 1700000000L,
        )
        val m3uBody = """
            #EXTM3U
            #EXTVLCOPT:http-user-agent=GyroTest/1.0
            #EXTINF:-1,Stream A
            https://example.com/a.mp4
            #EXTINF:-1,Stream B
            https://example.com/b.mp4
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("gyro_test", M3uPlaylistParser.parse(m3uBody))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                loadFromUri(TestUri(url))

            override suspend fun scanLocalM3uFiles() = listOf(sampleFile)
        }

        val vm = FavoritesViewModel(makeFavoritesRepo(), makeSettingsRepo(), m3uRepo)
        assertEquals(listOf(sampleFile), vm.localM3uFiles.value)

        var playedFirst: VideoMediaItem? = null
        var playedList: List<VideoMediaItem> = emptyList()
        var playedHeaders: Map<String, String> = emptyMap()
        vm.openLocalM3u(
            file = sampleFile,
            onPlayPlaylist = { first, list, headers ->
                playedFirst = first
                playedList = list
                playedHeaders = headers
            },
            onPlaySingle = { error("Should not fall back to single") },
            onError = { error("Should not fail") },
        )

        assertEquals(2, playedList.size)
        assertEquals("Stream A", playedFirst?.displayName)
        assertEquals("GyroTest/1.0", playedHeaders["User-Agent"])
    }

    @Test
    fun openLocalM3uFallsBackToSingleForHlsMediaPlaylist() {
        val sampleFile = LocalM3uFile(
            uriString = "content://media/external/file/99",
            displayName = "live.m3u8",
            folderName = "Download",
            sizeBytes = 128L,
            dateModified = 1700000000L,
        )
        val hlsBody = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg0.ts
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("live", M3uPlaylistParser.parse(hlsBody))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                loadFromUri(TestUri(url))

            override suspend fun scanLocalM3uFiles() = listOf(sampleFile)
        }

        val vm = FavoritesViewModel(makeFavoritesRepo(), makeSettingsRepo(), m3uRepo)
        var singleUri: Uri? = null
        vm.openLocalM3u(
            file = sampleFile,
            onPlayPlaylist = { _, _, _ -> error("Should not expand HLS media playlist") },
            onPlaySingle = { singleUri = it },
            onError = { error("Should not fail") },
        )

        assertEquals("content://media/external/file/99", singleUri.toString())
    }

    @Test
    fun importLocalM3uToCollectionCreatesFolderAndAddsEntries() {
        val favRepo = makeFavoritesRepo()
        coEvery { favRepo.createFolder(null, "gyro_test") } returns FavoriteNode(
            id = "folder-1",
            parentId = null,
            isFolder = true,
            title = "gyro_test",
            targetUri = "",
            createdAtEpochMs = 1L,
        )
        coEvery { favRepo.addItems("folder-1", any()) } returns 2

        val sampleFile = LocalM3uFile(
            uriString = "content://media/external/file/7234",
            displayName = "gyro_test.m3u",
            folderName = "Download",
            sizeBytes = 588L,
            dateModified = 1700000000L,
        )
        val m3uBody = """
            #EXTM3U
            #EXTINF:-1,One
            https://example.com/1.mp4
            #EXTINF:-1,Two
            https://example.com/2.mp4
        """.trimIndent()
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("gyro_test", M3uPlaylistParser.parse(m3uBody))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                loadFromUri(TestUri(url))
        }

        val vm = FavoritesViewModel(favRepo, makeSettingsRepo(), m3uRepo)
        var resultPair: Pair<String, Int>? = null
        vm.importLocalM3uToCollection(
            file = sampleFile,
            onResult = { title, count -> resultPair = title to count },
            onError = { error("Should not fail") },
        )

        assertEquals("gyro_test" to 2, resultPair)
        coVerify {
            favRepo.addItems(
                "folder-1",
                listOf("https://example.com/1.mp4" to "One", "https://example.com/2.mp4" to "Two"),
            )
        }
        assertTrue(resultPair != null)
    }

    @Test
    fun deleteLocalM3uFileRemovesFromState() = kotlinx.coroutines.test.runTest {
        val sampleFile = LocalM3uFile(
            uriString = "content://media/external/file/7234",
            displayName = "gyro_test.m3u",
            folderName = "Download",
            sizeBytes = 588L,
            dateModified = 1700000000L,
        )
        var currentFiles = listOf(sampleFile)
        val m3uRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("gyro_test", M3uPlaylistParser.parse(""))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                loadFromUri(TestUri(url))

            override suspend fun scanLocalM3uFiles() = currentFiles

            override suspend fun deleteLocalM3uFile(uri: Uri): MediaDeleteResult {
                currentFiles = currentFiles.filterNot { it.uriString == uri.toString() }
                return MediaDeleteResult.Deleted
            }
        }

        val vm = FavoritesViewModel(makeFavoritesRepo(), makeSettingsRepo(), m3uRepo)
        assertEquals(1, vm.localM3uFiles.value.size)

        val result = vm.deleteLocalM3uFile(sampleFile)
        assertEquals(MediaDeleteResult.Deleted, result)
        assertTrue(vm.localM3uFiles.value.isEmpty())
    }

    @Test
    fun localM3uFolderIdRoundTripsUri() {
        val uri = "content://media/external/file/7234"
        val folderId = localM3uFolderId(uri)
        assertTrue(isLocalM3uFolderId(folderId))
        assertEquals(uri, extractLocalM3uUri(folderId))
        assertEquals(null, extractLocalM3uUri("regular-folder-id"))
    }
}
