package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.TestUri
import coil3.ImageLoader
import coil3.asImage
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dev.gyro.core.common.media.StreamPosterKey
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultThumbnailRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var resolver: ContentResolver
    private lateinit var context: Context

    @Before
    fun setUp() {
        resolver = mockk(relaxed = true)
        context = mockk(relaxed = true) {
            every { contentResolver } returns resolver
        }
        mockkConstructor(MediaMetadataRetriever::class)
        every { anyConstructed<MediaMetadataRetriever>().setDataSource(any<Context>(), any()) } just Runs
        every { anyConstructed<MediaMetadataRetriever>().release() } just Runs
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun getThumbnail_bucketsTimeToOneSecondGranularity() = runTest(testDispatcher) {
        val fakeBitmap = mockk<Bitmap>(relaxed = true) {
            every { isRecycled } returns false
            every { allocationByteCount } returns 4096
        }
        every {
            anyConstructed<MediaMetadataRetriever>().getScaledFrameAtTime(
                12_000_000L,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                240,
                136,
            )
        } returns fakeBitmap

        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher)
        val uri = TestUri("content://media/external/video/media/1")

        val result = repository.getThumbnail(uri, timeMs = 12_999L)

        assertSame(fakeBitmap, result)
        verify(exactly = 1) {
            anyConstructed<MediaMetadataRetriever>().getScaledFrameAtTime(
                12_000_000L,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                240,
                136,
            )
        }
    }

    @Test
    fun getArtwork_delegatesToSharedImageLoaderAndReturnsBitmapOnSuccess() = runTest(testDispatcher) {
        val uri = TestUri("content://media/external/video/media/42")
        val artworkBitmap = mockk<Bitmap>(relaxed = true)
        val imageLoader = mockk<ImageLoader>()
        val requestSlot = slot<ImageRequest>()
        val successResult = mockk<SuccessResult> {
            every { image } returns artworkBitmap.asImage()
        }
        coEvery { imageLoader.execute(capture(requestSlot)) } returns successResult

        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher, imageLoaderProvider = { imageLoader })
        val result = repository.getArtwork(uri, width = 720, height = 1280)

        assertSame(artworkBitmap, result)
        assertEquals(uri, requestSlot.captured.data)
        coVerify(exactly = 1) { imageLoader.execute(any()) }
    }

    @Test
    fun getArtwork_returnsNullOnErrorResultOrInvalidInput() = runTest(testDispatcher) {
        val uri = TestUri("content://media/external/video/media/99")
        val imageLoader = mockk<ImageLoader>()
        val errorResult = mockk<ErrorResult>()
        coEvery { imageLoader.execute(any()) } returns errorResult

        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher, imageLoaderProvider = { imageLoader })

        assertNull(repository.getArtwork(null, width = 720, height = 1280))
        assertNull(repository.getArtwork(uri, width = 0, height = 1280))
        assertNull(repository.getArtwork(uri, width = 720, height = 0))
        coVerify(exactly = 0) { imageLoader.execute(any()) }

        assertNull(repository.getArtwork(uri, width = 320, height = 180))
        coVerify(exactly = 1) { imageLoader.execute(any()) }
    }

    @Test
    fun getArtwork_skipsNetworkStreamUrls() = runTest(testDispatcher) {
        val imageLoader = mockk<ImageLoader>()
        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher, imageLoaderProvider = { imageLoader })

        assertNull(repository.getArtwork(TestUri("https://example.com/movie.mp4"), width = 720, height = 1280))
        assertNull(repository.getArtwork(TestUri("http://example.com/movie.mp4"), width = 720, height = 1280))
        assertNull(repository.getArtwork(TestUri("rtsp://example.com/live"), width = 720, height = 1280))
        assertNull(repository.getArtwork(TestUri("gyrodav://source/movie.mp4"), width = 720, height = 1280))
        assertNull(repository.getArtwork(TestUri("gyroopenlist://source/movie.mp4"), width = 720, height = 1280))
        coVerify(exactly = 0) { imageLoader.execute(any()) }
    }

    @Test
    fun canExtractFrames_onlyAcceptsLocalSchemes() = runTest(testDispatcher) {
        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher)

        assertEquals(true, repository.canExtractFrames(TestUri("content://media/external/video/media/1")))
        assertEquals(true, repository.canExtractFrames(TestUri("file:///storage/emulated/0/movie.mp4")))
        assertEquals(false, repository.canExtractFrames(TestUri("https://example.com/movie.mp4")))
        assertEquals(false, repository.canExtractFrames(TestUri("gyrodav://source/movie.mp4")))
        assertEquals(false, repository.canExtractFrames(TestUri("gyroopenlist://source/movie.mp4")))
        assertEquals(false, repository.canExtractFrames(null))
    }

    @Test
    fun getThumbnail_returnsNullForRemoteUriWithoutTouchingRetriever() = runTest(testDispatcher) {
        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher)

        assertNull(repository.getThumbnail(TestUri("gyrodav://source/movie.mp4"), timeMs = 1_000L))
        assertNull(repository.getThumbnail(TestUri("https://example.com/movie.mp4"), timeMs = 1_000L))
        verify(exactly = 0) { anyConstructed<MediaMetadataRetriever>().setDataSource(any<Context>(), any()) }
    }

    @Test
    fun getThumbnail_routesM3u8AndTsToNativeExtractorFirst() = runTest(testDispatcher) {
        val tempDir = java.nio.file.Files.createTempDirectory("gyro_thumb_test").toFile()
        try {
            val hlsFile = java.io.File(tempDir, "index.m3u8").apply { writeText("#EXTM3U") }
            val tsFile = java.io.File(tempDir, "sample.ts").apply { writeBytes(byteArrayOf(0x47, 0, 0, 0)) }
            val nativeBitmap = mockk<Bitmap>(relaxed = true) {
                every { isRecycled } returns false
                every { allocationByteCount } returns 4096
            }
            val calls = mutableListOf<Pair<String, Long>>()
            var releases = 0
            val imageLoader = mockk<ImageLoader>(relaxed = true)
            val repository = DefaultThumbnailRepository(
                context = context,
                scope = backgroundScope,
                ioDispatcher = testDispatcher,
                imageLoaderProvider = { imageLoader },
                filmstripDiskCacheProvider = { null },
                nativeFrameExtractor = { file, timeMs, _, _ ->
                    calls += file.name to timeMs
                    nativeBitmap
                },
                nativeFrameReleaser = { releases++ },
            )

            val hlsResult = repository.getThumbnail(TestUri("file://${hlsFile.absolutePath}"), timeMs = 5_400L)
            assertSame(nativeBitmap, hlsResult)
            assertEquals(listOf("index.m3u8" to 5_000L), calls)

            val tsResult = repository.getThumbnail(TestUri("file://${tsFile.absolutePath}"), timeMs = 12_900L)
            assertSame(nativeBitmap, tsResult)
            assertEquals(listOf("index.m3u8" to 5_000L, "sample.ts" to 12_000L), calls)
            assertEquals(1, releases)

            verify(exactly = 0) { anyConstructed<MediaMetadataRetriever>().setDataSource(any<String>()) }
            repository.release()
            assertEquals(2, releases)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun getThumbnail_fallsBackToNativeWhenRetrieverReturnsNullForMp4() = runTest(testDispatcher) {
        val tempFile = java.io.File.createTempFile("gyro_thumb_mp4", ".mp4")
        try {
            val nativeBitmap = mockk<Bitmap>(relaxed = true) {
                every { isRecycled } returns false
                every { allocationByteCount } returns 4096
            }
            every { anyConstructed<MediaMetadataRetriever>().setDataSource(tempFile.absolutePath) } just Runs
            every {
                anyConstructed<MediaMetadataRetriever>().getScaledFrameAtTime(any(), any(), any(), any())
            } returns null
            var nativeCalls = 0
            val imageLoader = mockk<ImageLoader>(relaxed = true)
            val repository = DefaultThumbnailRepository(
                context = context,
                scope = backgroundScope,
                ioDispatcher = testDispatcher,
                imageLoaderProvider = { imageLoader },
                filmstripDiskCacheProvider = { null },
                nativeFrameExtractor = { _, timeMs, _, _ ->
                    nativeCalls++
                    assertEquals(3_000L, timeMs)
                    nativeBitmap
                },
                nativeFrameReleaser = {},
            )

            val result = repository.getThumbnail(TestUri("file://${tempFile.absolutePath}"), timeMs = 3_750L)
            assertSame(nativeBitmap, result)
            assertEquals(1, nativeCalls)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun getThumbnail_remembersFailedBucketsUntilRelease() = runTest(testDispatcher) {
        val tempFile = java.io.File.createTempFile("gyro_thumb_fail", ".m3u8")
        try {
            var nativeCalls = 0
            val imageLoader = mockk<ImageLoader>(relaxed = true)
            val repository = DefaultThumbnailRepository(
                context = context,
                scope = backgroundScope,
                ioDispatcher = testDispatcher,
                imageLoaderProvider = { imageLoader },
                filmstripDiskCacheProvider = { null },
                nativeFrameExtractor = { _, _, _, _ ->
                    nativeCalls++
                    null
                },
                nativeFrameReleaser = {},
            )
            every { anyConstructed<MediaMetadataRetriever>().setDataSource(tempFile.absolutePath) } just Runs
            every {
                anyConstructed<MediaMetadataRetriever>().getScaledFrameAtTime(any(), any(), any(), any())
            } returns null
            val uri = TestUri("file://${tempFile.absolutePath}")

            assertNull(repository.getThumbnail(uri, timeMs = 2_100L))
            assertNull(repository.getThumbnail(uri, timeMs = 2_900L))
            assertEquals(1, nativeCalls)

            repository.release()
            assertNull(repository.getThumbnail(uri, timeMs = 2_100L))
            assertEquals(2, nativeCalls)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun peekThumbnail_returnsMemoryCachedFrameWithoutTriggeringIo() = runTest(testDispatcher) {
        val fakeBitmap = mockk<Bitmap>(relaxed = true) {
            every { isRecycled } returns false
            every { allocationByteCount } returns 4096
        }
        every {
            anyConstructed<MediaMetadataRetriever>().getScaledFrameAtTime(
                8_000_000L,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                240,
                136,
            )
        } returns fakeBitmap

        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher)
        val uri = TestUri("content://media/external/video/media/7")

        assertNull(repository.peekThumbnail(uri, timeMs = 8_500L))
        assertSame(fakeBitmap, repository.getThumbnail(uri, timeMs = 8_200L))
        assertSame(fakeBitmap, repository.peekThumbnail(uri, timeMs = 8_999L))
        verify(exactly = 1) {
            anyConstructed<MediaMetadataRetriever>().getScaledFrameAtTime(
                8_000_000L,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                240,
                136,
            )
        }

        repository.release()
        assertNull(repository.peekThumbnail(uri, timeMs = 8_500L))
    }

    @Test
    fun getStreamArtwork_loadsDirectPosterUnderSharedStreamCacheKey() = runTest(testDispatcher) {
        val stream = "https://cdn.example.com/live/index.m3u8?token=abc"
        val posterUrl = "https://cdn.example.com/poster.jpg"
        val posterBitmap = mockk<Bitmap>(relaxed = true)
        val remoteLoader = mockk<ImageLoader>()
        val requestSlot = slot<ImageRequest>()
        coEvery { remoteLoader.execute(capture(requestSlot)) } returns mockk<SuccessResult> {
            every { image } returns posterBitmap.asImage()
        }
        val repository = DefaultThumbnailRepository(
            context = context,
            scope = backgroundScope,
            ioDispatcher = testDispatcher,
            imageLoaderProvider = { mockk(relaxed = true) },
            remoteImageLoaderProvider = { remoteLoader },
        )

        val result = repository.getStreamArtwork(
            streamUri = stream,
            posterUrl = posterUrl,
            headers = mapOf("Referer" to "https://site.example"),
            width = 512,
            height = 512,
        )

        assertSame(posterBitmap, result)
        val request = requestSlot.captured
        assertEquals(posterUrl, request.data)
        assertEquals(StreamPosterKey.of(stream), request.memoryCacheKey)
        assertEquals(StreamPosterKey.of(stream), request.diskCacheKey)
    }

    @Test
    fun getStreamArtwork_withoutPosterReadsCachedStreamPosterOnly() = runTest(testDispatcher) {
        val stream = "https://cdn.example.com/live/index.m3u8?token=abc#player"
        val cachedBitmap = mockk<Bitmap>(relaxed = true)
        val remoteLoader = mockk<ImageLoader>()
        val requestSlot = slot<ImageRequest>()
        coEvery { remoteLoader.execute(capture(requestSlot)) } returns mockk<SuccessResult> {
            every { image } returns cachedBitmap.asImage()
        }
        val repository = DefaultThumbnailRepository(
            context = context,
            scope = backgroundScope,
            ioDispatcher = testDispatcher,
            imageLoaderProvider = { mockk(relaxed = true) },
            remoteImageLoaderProvider = { remoteLoader },
        )

        val result = repository.getStreamArtwork(
            streamUri = stream,
            posterUrl = null,
            headers = emptyMap(),
            width = 512,
            height = 512,
        )

        assertSame(cachedBitmap, result)
        val request = requestSlot.captured
        assertEquals(StreamPosterKey.normalize(stream), request.data)
        assertEquals(StreamPosterKey.of(stream), request.diskCacheKey)
        assertEquals(CachePolicy.DISABLED, request.networkCachePolicy)
        assertEquals(CachePolicy.READ_ONLY, request.diskCachePolicy)
    }

    @Test
    fun getStreamArtwork_ignoresBlankStreamUriWithoutTouchingLoader() = runTest(testDispatcher) {
        val remoteLoader = mockk<ImageLoader>()
        val repository = DefaultThumbnailRepository(
            context = context,
            scope = backgroundScope,
            ioDispatcher = testDispatcher,
            imageLoaderProvider = { mockk(relaxed = true) },
            remoteImageLoaderProvider = { remoteLoader },
        )

        assertNull(repository.getStreamArtwork(streamUri = null, posterUrl = "https://cdn.example.com/poster.jpg"))
        assertNull(repository.getStreamArtwork(streamUri = "  ", posterUrl = null))
        coVerify(exactly = 0) { remoteLoader.execute(any()) }
    }
}
