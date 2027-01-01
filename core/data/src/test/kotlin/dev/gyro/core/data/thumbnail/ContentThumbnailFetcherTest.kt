package dev.gyro.core.data.thumbnail

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.CancellationSignal
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.request.CachePolicy
import coil3.request.Options
import coil3.size.Dimension
import coil3.size.Size
import coil3.toUri
import coil3.video.VideoFrameDecoder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ContentThumbnailFetcherTest {

    private val context: Context = mockk(relaxed = true)
    private val contentResolver: ContentResolver = mockk(relaxed = true)
    private val imageLoader: ImageLoader = mockk(relaxed = true)
    private val options: Options = mockk(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic(Uri::class)
        every { context.contentResolver } returns contentResolver
        every { Uri.parse(any()) } returns mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun factory_returnsNullForNonContentUri() {
        val fileUri = "file:///storage/emulated/0/Movies/test.mp4".toUri()
        val factory = ContentThumbnailFetcher.Factory(context)

        val fetcher = factory.create(fileUri, options, imageLoader)
        assertNull(fetcher)
    }

    @Test
    fun factory_createsFetcherForContentUri() {
        val contentUri = "content://media/external/video/media/42".toUri()
        val factory = ContentThumbnailFetcher.Factory(context)

        val fetcher = factory.create(contentUri, options, imageLoader)
        assertNotNull(fetcher)
    }

    @Test
    fun fetch_fallsBackToNullWhenContentResolverThrows() = runTest {
        val contentUri = mockk<Uri> {
            every { scheme } returns "content"
        }
        // The fetcher reads the requested size first; a relaxed mock hands back a bare Int there and
        // the cast to Dimension.Pixels blows up before the resolver is ever called.
        every { options.size } returns Size(Dimension.Pixels(240), Dimension.Pixels(136))
        every { contentResolver.loadThumbnail(any(), any(), any()) } throws RuntimeException("Decoder failure")

        val fetcher = ContentThumbnailFetcher(context, contentUri, options)
        val result = fetcher.fetch()

        // Should catch the exception silently and return null so the downstream VideoFrameDecoder takes over
        assertNull(result)
    }

    @Test
    fun fetch_returnsDiskCachedThumbnailWithoutCallingContentResolver() = runTest {
        val cacheFile = File.createTempFile("thumb_cache_", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }
        val contentUri = mockk<Uri> {
            every { scheme } returns "content"
            every { this@mockk.toString() } returns "content://media/external/video/media/42"
        }
        val snapshot = mockk<DiskCache.Snapshot>(relaxed = true) {
            every { data } returns cacheFile.toOkioPath()
        }
        val diskCache = mockk<DiskCache> {
            every { openSnapshot(any()) } returns snapshot
        }
        every { options.size } returns Size(Dimension.Pixels(240), Dimension.Pixels(135))
        every { options.diskCachePolicy } returns CachePolicy.ENABLED

        mockkStatic(BitmapFactory::class)
        val cachedBitmap = mockk<Bitmap>(relaxed = true)
        every { BitmapFactory.decodeFile(cacheFile.absolutePath) } returns cachedBitmap

        val fetcher = ContentThumbnailFetcher(context, contentUri, options, diskCache)
        val result = fetcher.fetch()

        assertNotNull(result)
        assertEquals(
            "content_thumb:content://media/external/video/media/42:240x135",
            ContentThumbnailFetcher.diskCacheKey(contentUri, 240, 135),
        )
        verify(exactly = 0) { contentResolver.loadThumbnail(any(), any(), any()) }
        verify(exactly = 1) { snapshot.close() }
    }

    @Test
    fun imageLoaderPipeline_routesAndroidContentUriToContentThumbnailFetcher() {
        every { context.applicationContext } returns context
        val realLoader = ImageLoader.Builder(context)
            .memoryCache(null)
            .diskCache(null)
            .components {
                add(ContentThumbnailFetcher.Factory(context))
                add(VideoFrameDecoder.Factory())
            }
            .build()

        val androidUri = mockk<Uri> {
            every { scheme } returns "content"
            every { this@mockk.toString() } returns "content://media/external/video/media/42"
        }

        val mapped = realLoader.components.map(androidUri, options)
        val fetcher = realLoader.components.newFetcher(mapped, options, realLoader)?.first

        assertTrue(
            "Expected ContentThumbnailFetcher to intercept Android content:// URIs before VideoFrameDecoder, got $fetcher",
            fetcher is ContentThumbnailFetcher,
        )
    }

    @Test
    fun fetch_cancelsCancellationSignalWhenCoroutineIsCancelledDuringLoadThumbnail() = runTest {
        val contentUri = mockk<Uri> {
            every { scheme } returns "content"
        }
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val cancelledWhileBlocked = AtomicBoolean(false)
        val mockSignal = mockk<CancellationSignal> {
            every { cancel() } answers {
                cancelledWhileBlocked.set(true)
                released.countDown()
            }
        }
        every { options.size } returns Size(Dimension.Pixels(240), Dimension.Pixels(136))
        every { contentResolver.loadThumbnail(any(), any(), any()) } answers {
            entered.countDown()
            released.await(2, TimeUnit.SECONDS)
            throw RuntimeException("cancelled")
        }

        val fetcher = ContentThumbnailFetcher(context, contentUri, options) { mockSignal }
        val job = launch(Dispatchers.IO) { fetcher.fetch() }
        assertTrue("loadThumbnail was never entered", entered.await(2, TimeUnit.SECONDS))
        job.cancel()
        assertTrue("CancellationSignal should cancel while loadThumbnail is blocking", released.await(2, TimeUnit.SECONDS))
        assertTrue(cancelledWhileBlocked.get())
        job.join()
    }
}
