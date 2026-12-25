package dev.gyro.core.data.thumbnail

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.asImage
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * High-performance Coil 3 [Fetcher] for video thumbnails.
 *
 * 1. Checks Coil's [DiskCache] first so already-extracted system thumbnails render immediately
 *    across cold starts without hitting MediaProvider again.
 * 2. Prioritizes [ContentResolver.loadThumbnail] on Android 10+ (API 29+), wiring coroutine
 *    cancellation synchronously to [CancellationSignal] so fast scrolling aborts in-flight Binder
 *    work immediately.
 * 3. If the system call fails or is unsupported, returning `null` gracefully falls back to the
 *    standard pipeline and [coil3.video.VideoFrameDecoder].
 */
class ContentThumbnailFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options,
    private val diskCache: DiskCache? = null,
    private val cancellationSignalFactory: () -> CancellationSignal = ::CancellationSignal,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

        val (width, height) = ThumbnailDiskCache.resolveTargetSize(options, DEFAULT_WIDTH, DEFAULT_HEIGHT)
        val cacheKey = diskCacheKey(uri, width, height)

        ThumbnailDiskCache.read(diskCache, cacheKey, options)?.let { cachedBitmap ->
            return ImageFetchResult(
                image = cachedBitmap.asImage(),
                isSampled = true,
                dataSource = DataSource.DISK,
            )
        }

        val signal = cancellationSignalFactory()
        val finished = AtomicBoolean(false)
        return coroutineScope {
            // Register synchronously on the cancelling thread so signal.cancel() fires while
            // ContentResolver.loadThumbnail is still blocked in Binder.
            val cancellationWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                suspendCancellableCoroutine<Unit> { cont ->
                    cont.invokeOnCancellation {
                        if (!finished.get()) {
                            signal.cancel()
                        }
                    }
                }
            }
            try {
                val bitmap = context.contentResolver.loadThumbnail(uri, Size(width, height), signal)
                ThumbnailDiskCache.write(diskCache, cacheKey, bitmap, options)
                ImageFetchResult(
                    image = bitmap.asImage(),
                    isSampled = true,
                    dataSource = DataSource.MEMORY,
                )
            } catch (e: CancellationException) {
                signal.cancel()
                throw e
            } catch (_: Exception) {
                // Unsupported provider, revoked grant or corrupted media falls back to next decoder
                null
            } finally {
                finished.set(true)
                cancellationWatcher.cancel()
            }
        }
    }

    class Factory(private val context: Context) : Fetcher.Factory<CoilUri> {
        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != ContentResolver.SCHEME_CONTENT) return null
            return ContentThumbnailFetcher(context, data.toAndroidUri(), options, imageLoader.diskCache)
        }
    }

    companion object {
        const val DEFAULT_WIDTH = ThumbnailDiskCache.DEFAULT_WIDTH
        const val DEFAULT_HEIGHT = ThumbnailDiskCache.DEFAULT_HEIGHT

        internal fun diskCacheKey(uri: Uri, width: Int, height: Int): String =
            ThumbnailDiskCache.contentKey(uri, width, height)
    }
}
