package dev.gyro.core.domain.usecase

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.testing.rules.MockUriRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ImportM3uPlaylistUseCaseTest {

    @get:Rule
    val mockUriRule = MockUriRule()

    private class FakeFavoritesRepo : FavoritesRepository {
        val folders = mutableListOf<FavoriteNode>()
        val batchItems = mutableListOf<Pair<String?, List<Pair<String, String>>>>()

        override fun observeChildren(parentId: String?): Flow<List<FavoriteNode>> = flowOf(emptyList())
        override fun observeNode(id: String): Flow<FavoriteNode?> = flowOf(null)
        override fun observeAll(): Flow<List<FavoriteNode>> = flowOf(folders)
        override suspend fun getNode(id: String): FavoriteNode? = null
        override suspend fun createFolder(parentId: String?, title: String): FavoriteNode {
            val node = FavoriteNode(
                id = "folder_${folders.size + 1}",
                parentId = parentId,
                isFolder = true,
                title = title,
                createdAtEpochMs = 1L,
            )
            folders += node
            return node
        }

        override suspend fun addItem(parentId: String?, targetUri: String, title: String): FavoriteNode =
            FavoriteNode("item", parentId, false, title, targetUri, 1L)

        override suspend fun addItems(parentId: String?, items: List<Pair<String, String>>): Int {
            batchItems += parentId to items
            return items.size
        }

        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun move(id: String, newParentId: String?) = Unit
        override suspend fun delete(id: String) = Unit
        override fun observeOverview(): Flow<FavoritesOverview> = flowOf(FavoritesOverview(0, 0))
    }

    @Test
    fun importsChannelsIntoCreatedPlaylistFolder() = runTest {
        val m3uText = """
            #EXTM3U
            #EXTINF:-1,Channel A
            https://live.example.com/a.m3u8
            #EXTINF:-1,Channel B
            https://live.example.com/b.m3u8
        """.trimIndent()
        val importRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("IPTV", M3uPlaylistParser.parse(m3uText))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                M3uDocument("IPTV", M3uPlaylistParser.parse(m3uText), url)
        }
        val favoritesRepo = FakeFavoritesRepo()
        val useCase = ImportM3uPlaylistUseCase(importRepo, favoritesRepo)

        val result = useCase.fromUri(TestUri("content://doc/iptv.m3u"), playlistTitle = "客厅直播").getOrThrow()

        assertEquals("客厅直播", result.folderTitle)
        assertEquals(2, result.itemCount)
        assertEquals("客厅直播", favoritesRepo.folders.single().title)
        assertEquals(
            listOf(
                "https://live.example.com/a.m3u8" to "Channel A",
                "https://live.example.com/b.m3u8" to "Channel B",
            ),
            favoritesRepo.batchItems.single().second,
        )
    }

    @Test
    fun hlsStreamUrlIsPreservedAsSinglePlaylistEntry() = runTest {
        val hls = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg1.ts
        """.trimIndent()
        val streamUrl = "https://live.example.com/master.m3u8"
        val importRepo = object : M3uImportRepository {
            override suspend fun loadFromUri(uri: Uri) =
                M3uDocument("master", M3uPlaylistParser.parse(hls))

            override suspend fun loadFromUrl(url: String, headers: Map<String, String>) =
                M3uDocument("master", M3uPlaylistParser.parse(hls, url), url)
        }
        val favoritesRepo = FakeFavoritesRepo()
        val useCase = ImportM3uPlaylistUseCase(importRepo, favoritesRepo)

        val result = useCase.fromUrl(streamUrl).getOrThrow()

        assertEquals(1, result.itemCount)
        assertTrue(favoritesRepo.batchItems.single().second == listOf(streamUrl to "master"))
    }
}
