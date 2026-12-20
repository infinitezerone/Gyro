package dev.gyro.core.data.identity

import dev.gyro.core.data.subtitle.VideoFingerprintExtractor
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.VideoFingerprint
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultMediaIdentityResolverTest {

    private val downloadTaskDao = mockk<DownloadTaskDao>()
    private val fingerprintExtractor = mockk<VideoFingerprintExtractor>()

    private fun resolver() = DefaultMediaIdentityResolver(
        downloadTaskDao = downloadTaskDao,
        fingerprintExtractor = fingerprintExtractor,
        ioDispatcher = Dispatchers.IO,
    )

    @Test
    fun resolve_keepsStableRemoteAndHttpReferencesWithoutFingerprinting() = runBlocking {
        coEvery { fingerprintExtractor.extract(any()) } throws IllegalStateException("must not fingerprint stable refs")
        assertEquals("https://example.test/video.mp4", resolver().resolve("https://example.test/video.mp4"))
        assertEquals(
            "gyrodav://nas-1/Movies/demo.mkv",
            resolver().resolve("gyrodav://nas-1/Movies/demo.mkv"),
        )
    }

    @Test
    fun resolve_mapsCompletedDownloadCopyBackToItsSourceTask() = runBlocking {
        val task = DownloadTaskEntity(
            id = "t1",
            sourceId = "",
            sourceType = "HTTP_URL",
            path = "https://example.test/video.mp4",
            totalBytes = 100L,
            downloadedBytes = 100L,
            status = "COMPLETED",
            localPath = "/storage/emulated/0/Android/data/x/files/offline_downloads/t1/video.mp4",
            errorMessage = null,
            etag = null,
            lastModified = null,
            createdAtMs = 1L,
            updatedAtMs = 1L,
            completedAtMs = 2L,
        )
        coEvery { downloadTaskDao.findByLocalPath(task.localPath!!) } returns task
        coEvery { fingerprintExtractor.extract(any()) } throws IllegalStateException("must use task identity")
        val uri = "file://" + task.localPath
        assertEquals("https://example.test/video.mp4", resolver().resolve(uri))
    }

    @Test
    fun resolve_usesContentFingerprintForOrdinaryLocalFile() = runBlocking {
        val uri = "file:///storage/movie.mp4"
        coEvery { downloadTaskDao.findByLocalPath("/storage/movie.mp4") } returns null
        coEvery { fingerprintExtractor.extract(uri) } returns VideoFingerprint(
            fileSizeBytes = 999L,
            openSubtitlesHash = "hash1",
            thunderCid = "hash2",
        )
        assertEquals("local:999:hash1:hash2", resolver().resolve(uri))
    }

    @Test
    fun resolve_returnsNullWhenLocalFingerprintIsUnavailable() = runBlocking {
        val uri = "content://media/external/video/7"
        coEvery { fingerprintExtractor.extract(uri) } returns null
        assertNull(resolver().resolve(uri))
    }
}

