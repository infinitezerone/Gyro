package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.TestUri
import coil3.ImageLoader
import coil3.asImage
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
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

        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher) { imageLoader }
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

        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher) { imageLoader }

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
        val repository = DefaultThumbnailRepository(context, backgroundScope, testDispatcher) { imageLoader }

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
}
