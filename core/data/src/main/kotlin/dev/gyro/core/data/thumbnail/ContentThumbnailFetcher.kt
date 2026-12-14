package dev.gyro.core.data.thumbnail

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import coil3.size.Dimension
import coil3.toAndroidUri
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException

/**
 * High-performance Coil 3 [Fetcher] for video thumbnails.
 *
 * 1. Checks Coil's [DiskCache] first so already-extracted system thumbnails render immediately
 *    across cold starts without hitting MediaProvider again.
 * 2. Prioritizes [ContentResolver.loadThumbnail] on Android 10+ (API 29+), allowing pre-cached
 *    system thumbnails to be returned without launching [android.media.MediaMetadataRetriever], and
 *    persists the decoded thumbnail into [DiskCache].
 * 3. If the system call fails or is unsupported, returning `null` gracefully falls back to the
 *    standard pipeline and [coil3.video.VideoFrameDecoder].
 */
class ContentThumbnailFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options,
    private val diskCache: DiskCache? = null,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

        val width = ((options.size.width as? Dimension.Pixels)?.px ?: DEFAULT_WIDTH).coerceAtLeast(64)
        val height = ((options.size.height as? Dimension.Pixels)?.px ?: DEFAULT_HEIGHT).coerceAtLeast(64)
        val cacheKey = diskCacheKey(uri, width, height)

        if (diskCache != null && options.diskCachePolicy.readEnabled) {
            readFromDiskCache(diskCache, cacheKey)?.let { cachedBitmap ->
                return ImageFetchResult(
                    image = cachedBitmap.asImage(),
                    isSampled = true,
                    dataSource = DataSource.DISK,
                )
            }
        }

        val signal = CancellationSignal()
        return try {
            val bitmap = context.contentResolver.loadThumbnail(uri, Size(width, height), signal)
            if (diskCache != null && options.diskCachePolicy.writeEnabled) {
                writeToDiskCache(diskCache, cacheKey, bitmap)
            }
            ImageFetchResult(
                image = bitmap.asImage(),
                isSampled = true,
                dataSource = DataSource.DISK,
            )
        } catch (e: CancellationException) {
            signal.cancel()
            throw e
        } catch (_: Throwable) {
            // Unsupported provider, revoked grant or corrupted media falls back to next decoder
            null
        }
    }

    private fun readFromDiskCache(cache: DiskCache, key: String): Bitmap? = runCatching {
        cache.openSnapshot(key)?.use { snapshot ->
            BitmapFactory.decodeFile(snapshot.data.toFile().absolutePath)
        }
    }.getOrNull()

    private fun writeToDiskCache(cache: DiskCache, key: String, bitmap: Bitmap) {
        val editor = runCatching { cache.openEditor(key) }.getOrNull() ?: return
        try {
            FileOutputStream(editor.data.toFile()).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, CACHE_JPEG_QUALITY, out)
            }
            editor.commit()
        } catch (_: Throwable) {
            runCatching { editor.abort() }
        }
    }

    class Factory(private val context: Context) : Fetcher.Factory<CoilUri> {
        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != ContentResolver.SCHEME_CONTENT) return null
            return ContentThumbnailFetcher(context, data.toAndroidUri(), options, imageLoader.diskCache)
        }
    }

    companion object {
        const val DEFAULT_WIDTH = 320
        const val DEFAULT_HEIGHT = 180
        private const val CACHE_JPEG_QUALITY = 82

        internal fun diskCacheKey(uri: Uri, width: Int, height: Int): String =
            "content_thumb:$uri:${width}x${height}"
    }
}
