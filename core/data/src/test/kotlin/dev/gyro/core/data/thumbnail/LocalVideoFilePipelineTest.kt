package dev.gyro.core.data.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import coil3.disk.DiskCache
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.CachePolicy
import coil3.request.Options
import coil3.size.Dimension
import coil3.size.Size
import coil3.toUri
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocalVideoFilePipelineTest {

    private lateinit var tempFile: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        tempFile = File.createTempFile("gyro_video_", ".ts").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x02))
            deleteOnExit()
        }
        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { cacheDir } returns tempFile.parentFile
        }
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            val raw = firstArg<String>()
            mockk<Uri>(relaxed = true) {
                every { path } returns raw.removePrefix("file://")
                every { scheme } returns "file"
            }
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun localVideoKey_changesWhenTargetSizeChanges() {
        val small = ThumbnailDiskCache.localVideoKey(tempFile, 320, 180)
        val large = ThumbnailDiskCache.localVideoKey(tempFile, 640, 360)
        assertNotEquals(small, large)
    }

    @Test
    fun fetcher_returnsSourceFetchResultOnCacheMiss_andDecoderMatchesMime() = runTest {
        val loader = VideoThumbnailLoader.build(context, StandardTestDispatcher(testScheduler))
        val options = Options(
            context = context,
            size = Size(Dimension.Pixels(320), Dimension.Pixels(180)),
            diskCachePolicy = CachePolicy.ENABLED,
        )
        val uri = "file://${tempFile.absolutePath}".toUri()
        val fetcher = LocalVideoFileFetcher(uri, options, diskCache = null)
        val result = fetcher.fetch()

        assertTrue("Expected SourceFetchResult so decoding stays on decoder pool, got $result", result is SourceFetchResult)
        val sourceResult = result as SourceFetchResult
        assertEquals(LOCAL_VIDEO_FILE_MIME, sourceResult.mimeType)

        val decoder = loader.components.newDecoder(sourceResult, options, loader)?.first
        assertTrue("Expected LocalVideoFileDecoder to handle $LOCAL_VIDEO_FILE_MIME, got $decoder", decoder is LocalVideoFileDecoder)
    }

    @Test
    fun fetcher_respectsDiskCacheReadDisabledPolicy() = runTest {
        val cacheFile = File.createTempFile("gyro_cache_", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }
        val snapshot = mockk<DiskCache.Snapshot>(relaxed = true) {
            every { data } returns cacheFile.toOkioPath()
        }
        val diskCache = mockk<DiskCache> {
            every { openSnapshot(any()) } returns snapshot
        }
        val optionsDisabled = Options(
            context = context,
            size = Size(Dimension.Pixels(320), Dimension.Pixels(180)),
            diskCachePolicy = CachePolicy.WRITE_ONLY,
        )
        val uri = "file://${tempFile.absolutePath}".toUri()
        val fetcher = LocalVideoFileFetcher(uri, optionsDisabled, diskCache)
        val result = fetcher.fetch()

        assertTrue(result is SourceFetchResult)
        verify(exactly = 0) { diskCache.openSnapshot(any()) }
    }

    @Test
    fun fetcher_returnsImageFetchResultOnCacheHit() = runTest {
        val cacheFile = File.createTempFile("gyro_cache_hit_", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }
        val snapshot = mockk<DiskCache.Snapshot>(relaxed = true) {
            every { data } returns cacheFile.toOkioPath()
        }
        val diskCache = mockk<DiskCache> {
            every { openSnapshot(any()) } returns snapshot
        }
        mockkStatic(BitmapFactory::class)
        every { BitmapFactory.decodeFile(cacheFile.absolutePath) } returns mockk<Bitmap>(relaxed = true)

        val options = Options(
            context = context,
            size = Size(Dimension.Pixels(320), Dimension.Pixels(180)),
            diskCachePolicy = CachePolicy.ENABLED,
        )
        val uri = "file://${tempFile.absolutePath}".toUri()
        val fetcher = LocalVideoFileFetcher(uri, options, diskCache)
        val result = fetcher.fetch()

        assertTrue(result is ImageFetchResult)
        verify(exactly = 1) { snapshot.close() }
    }

    @Test
    fun fetcher_returnsNullForMissingFile() = runTest {
        val missing = File(tempFile.parentFile, "definitely_missing_12345.mkv")
        val options = Options(
            context = context,
            size = Size(Dimension.Pixels(320), Dimension.Pixels(180)),
        )
        val fetcher = LocalVideoFileFetcher("file://${missing.absolutePath}".toUri(), options, diskCache = null)
        assertNull(fetcher.fetch())
    }

    @Test
    fun decodePackedRgbaFrame_rejectsInvalidPayloads() {
        assertNull(VideoThumbnailLoader.decodePackedRgbaFrame(null))
        assertNull(VideoThumbnailLoader.decodePackedRgbaFrame(ByteArray(4)))
        // 2x2 claims 16 pixel bytes after the 8-byte header, only 4 supplied.
        assertNull(VideoThumbnailLoader.decodePackedRgbaFrame(byteArrayOf(2, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0)))
        // Zero dimensions.
        assertNull(VideoThumbnailLoader.decodePackedRgbaFrame(byteArrayOf(0, 0, 0, 0, 2, 0, 0, 0)))
    }
}
