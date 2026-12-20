package dev.gyro.core.data.repository

import dev.gyro.core.data.identity.MediaIdentityResolver
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.model.MediaIdentity
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultFavoritesRepositoryTest {

    @Test
    fun addItem_dedupesEquivalentSignedUrlsByMediaIdentity() = runBlocking {
        val dao = mockk<FavoriteNodeDao>(relaxed = true)
        val stored = mutableListOf<FavoriteNodeEntity>()
        coEvery { dao.findByIdentity(null, any()) } answers {
            val identity = secondArg<String>()
            stored.firstOrNull { it.parentId == null && it.identity == identity }
        }
        coEvery { dao.findByUri(null, any()) } returns null
        coEvery { dao.upsert(any()) } answers {
            stored += firstArg<FavoriteNodeEntity>()
        }
        val resolver = MediaIdentityResolver { MediaIdentity.fromStableReference(it) }
        val repo = DefaultFavoritesRepository(dao, Dispatchers.IO, resolver)

        val first = repo.addItem(null, "https://cdn.example/video.mp4?token=one", "A")
        val second = repo.addItem(null, "https://cdn.example/video.mp4?token=two", "B")

        assertEquals(first.id, second.id)
        assertEquals("https://cdn.example/video.mp4", first.identity)
        assertEquals(1, stored.size)
    }

    @Test
    fun addItem_promotesLegacyUriKeyedFavoriteToItsIdentity() = runBlocking {
        val dao = mockk<FavoriteNodeDao>(relaxed = true)
        val legacy = FavoriteNodeEntity(
            id = "legacy-1",
            parentId = null,
            isFolder = false,
            title = "Old",
            targetUri = "https://cdn.example/video.mp4?token=old",
            createdAtEpochMs = 1L,
            identity = "https://cdn.example/video.mp4?token=old",
        )
        coEvery { dao.findByIdentity(null, "https://cdn.example/video.mp4") } returns null
        coEvery { dao.findByUri(null, legacy.targetUri) } returns legacy
        coEvery { dao.upsert(any()) } returns Unit
        val resolver = MediaIdentityResolver { MediaIdentity.fromStableReference(it) }
        val repo = DefaultFavoritesRepository(dao, Dispatchers.IO, resolver)

        val result = repo.addItem(null, legacy.targetUri, "Old")

        assertEquals("legacy-1", result.id)
        assertEquals("https://cdn.example/video.mp4", result.identity)
        io.mockk.coVerify(exactly = 1) {
            dao.upsert(match { it.id == "legacy-1" && it.identity == "https://cdn.example/video.mp4" })
        }
    }

    @Test
    fun addItems_skipsDuplicatesThatOnlyDifferBySignatureParams() = runBlocking {
        val dao = mockk<FavoriteNodeDao>(relaxed = true)
        val added = mutableListOf<FavoriteNodeEntity>()
        coEvery { dao.getChildren(null) } returns emptyList()
        coEvery { dao.upsertAll(any()) } answers { added += firstArg<List<FavoriteNodeEntity>>() }
        val resolver = MediaIdentityResolver { MediaIdentity.fromStableReference(it) }
        val repo = DefaultFavoritesRepository(dao, Dispatchers.IO, resolver)

        val count = repo.addItems(
            null,
            listOf(
                "https://cdn.example/a.mp4?token=1" to "A",
                "https://cdn.example/a.mp4?token=2" to "A again",
                "https://cdn.example/b.mp4?token=1" to "B",
            ),
        )

        assertEquals(2, count)
        assertEquals(listOf("https://cdn.example/a.mp4", "https://cdn.example/b.mp4"), added.map { it.identity })
        assertEquals(2, added.size)
    }
}
