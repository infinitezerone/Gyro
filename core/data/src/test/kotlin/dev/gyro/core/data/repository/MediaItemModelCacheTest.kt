package dev.gyro.core.data.repository

import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class MediaItemModelCacheTest {

    private fun row(
        uri: String = "content://media/1",
        displayName: String = "movie.mp4",
        sizeBytes: Long = 1024L,
    ) = MediaItemEntity(
        uri = uri,
        source = MediaSource.MEDIASTORE,
        mediaId = 1L,
        displayName = displayName,
        durationMs = 1000L,
        sizeBytes = sizeBytes,
        width = 1920,
        height = 1080,
        dateModified = 100L,
        folderName = "Movies",
        folderKey = "ms:Movies/",
        mimeType = "video/mp4",
        isVisible = true,
        metadataUpdatedAt = 1L,
    )

    @Test
    fun unchangedRowsReuseThePreviousModelInstance() {
        val cache = MediaItemModelCache()

        val first = cache.map(listOf(row()))
        val second = cache.map(listOf(row()))

        assertSame(first[0], second[0])
    }

    @Test
    fun modelFieldsChangingRebuildsTheModel() {
        val cache = MediaItemModelCache()

        val first = cache.map(listOf(row(displayName = "a.mp4")))
        val second = cache.map(listOf(row(displayName = "b.mp4")))

        assertNotSame(first[0], second[0])
        assertEquals("b.mp4", second[0].displayName)
    }

    @Test
    fun metadataUpdatedAtAloneDoesNotRebuildTheModel() {
        val cache = MediaItemModelCache()

        val first = cache.map(listOf(row()))
        val second = cache.map(listOf(row().copy(metadataUpdatedAt = 999L)))

        assertSame(first[0], second[0])
    }

    @Test
    fun distinctUrisKeepDistinctModels() {
        val cache = MediaItemModelCache()

        val models = cache.map(
            listOf(row(uri = "content://media/1"), row(uri = "content://media/2")),
        )

        assertEquals(2, models.size)
        assertNotSame(models[0], models[1])
    }
}
