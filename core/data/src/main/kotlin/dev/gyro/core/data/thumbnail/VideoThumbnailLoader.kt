package dev.gyro.core.data.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri as AndroidUri
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.video.VideoFrameDecoder
import dev.gyro.core.data.repository.isLocalThumbnailScheme
import dev.gyro.core.data.repository.isLocalThumbnailUri
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher
import okio.Path.Companion.toOkioPath

/**
 * Local-only Coil 3 [ImageLoader] shared across library grids, the player poster layer, and
 * media notification artwork:
 *
 * 1. [LocalOnlyGuardInterceptor] refuses non-local schemes so remote streams never leak into this
 *    pipeline.
 * 2. [ContentThumbnailFetcher] fetches pre-rendered system thumbnails (MediaStore and SAF) with
 *    real [android.os.CancellationSignal] propagation.
 * 3. [LocalVideoFileFetcher] handles fast cache hits on the fetcher pool and hands off misses to
 *    [LocalVideoFileDecoder] on the bounded decoder pool (`limitedParallelism(2)`).
 * 4. [VideoFrameDecoder] serves as the fallback when system thumbnails are unavailable.
 *
 * In production the instance is constructed by Hilt via [ThumbnailModule] using the injected
 * [dev.gyro.core.common.dispatcher.GyroDispatchers.IO] dispatcher and installed from
 * `GyroApplication` via [ThumbnailLoaderInstaller].
 */
object VideoThumbnailLoader {
    private const val MAX_MEMORY_CACHE_PERCENT = 0.12
    private const val MAX_DISK_CACHE_BYTES = 64L * 1024L * 1024L
    private const val DISK_CACHE_DIR_NAME = "coil3_disk_cache"
    private const val MAX_CONCURRENT_FETCHERS = 4
    private const val MAX_CONCURRENT_DECODERS = 2

    @Volatile
    private var installed: ImageLoader? = null

    @Volatile
    private var nativeFrameExtractor: ((File, Int, Int) -> Bitmap?)? = null

    @Volatile
    private var nativeSeekFrameExtractor: ((File, Long, Int, Int) -> Bitmap?)? = null

    @Volatile
    private var nativeFrameExtractorReleaser: (() -> Unit)? = null

    fun install(imageLoader: ImageLoader) {
        installed = imageLoader
    }

    fun installNativeFrameExtractor(extractor: ((File, Int, Int) -> Bitmap?)?) {
        nativeFrameExtractor = extractor
    }

    fun installNativeSeekFrameExtractor(
        extractor: ((File, Long, Int, Int) -> Bitmap?)?,
        releaser: (() -> Unit)? = null,
    ) {
        nativeSeekFrameExtractor = extractor
        nativeFrameExtractorReleaser = releaser
    }

    internal fun extractNativeFrame(file: File, maxWidth: Int, maxHeight: Int): Bitmap? =
        nativeFrameExtractor?.invoke(file, maxWidth, maxHeight)

    internal fun extractNativeFrameAt(
        file: File,
        timeMs: Long,
        maxWidth: Int,
        maxHeight: Int,
    ): Bitmap? = nativeSeekFrameExtractor?.invoke(file, timeMs, maxWidth, maxHeight)

    internal fun releaseNativeFrameExtractor() {
        nativeFrameExtractorReleaser?.invoke()
    }

    /** Decodes an 8-byte `(width, height)` LE header followed by packed RGBA8888 pixels. */
    fun decodePackedRgbaFrame(packed: ByteArray?): Bitmap? {
        if (packed == null || packed.size < PACKED_FRAME_HEADER_BYTES) return null
        val width = readLeInt(packed, 0)
        val height = readLeInt(packed, 4)
        if (width <= 0 || height <= 0) return null
        val pixelBytes = width.toLong() * height.toLong() * 4L
        if (pixelBytes <= 0L || packed.size.toLong() < PACKED_FRAME_HEADER_BYTES + pixelBytes) {
            return null
        }
        return try {
            val bitmap = createBitmap(width, height)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packed, PACKED_FRAME_HEADER_BYTES, pixelBytes.toInt()))
            // Video frames from FFmpeg are opaque RGBA; clearing hasAlpha avoids PNG disk fallback
            // and lets RenderThread skip alpha blending when drawing thumbnails.
            bitmap.setHasAlpha(false)
            bitmap
        } catch (_: Exception) {
            null
        }
    }

    private fun readLeInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private const val PACKED_FRAME_HEADER_BYTES = 8

    fun get(context: Context): ImageLoader {
        installed?.let { return it }
        val appContext = context.applicationContext
        return synchronized(this) {
            installed ?: build(appContext, ioDispatcher = null).also { installed = it }
        }
    }

    fun build(context: Context, ioDispatcher: CoroutineDispatcher?): ImageLoader {
        val appContext = context.applicationContext
        return ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(appContext, MAX_MEMORY_CACHE_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve(DISK_CACHE_DIR_NAME).toOkioPath())
                    .maxSizeBytes(MAX_DISK_CACHE_BYTES)
                    .build()
            }
            .apply {
                if (ioDispatcher != null) {
                    fetcherCoroutineContext(ioDispatcher.limitedParallelism(MAX_CONCURRENT_FETCHERS))
                    decoderCoroutineContext(ioDispatcher.limitedParallelism(MAX_CONCURRENT_DECODERS))
                }
            }
            .components {
                add(LocalOnlyGuardInterceptor)
                add(ContentThumbnailFetcher.Factory(appContext))
                add(LocalVideoFileFetcher.Factory())
                add(LocalVideoFileDecoder.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .build()
    }

    /**
     * Only local media schemes may reach this loader. Library rows, history entries, playlist rows,
     * the player poster layer and notification artwork all pass the media URI here; allowing any
     * non-local scheme would let a remote video URL be fetched as an image (the loader has no
     * network fetcher registered, so an allowlist keeps that property true even if dependencies
     * change later).
     */
    private object LocalOnlyGuardInterceptor : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            if (!isLocalThumbnailData(chain.request.data)) {
                return ErrorResult(
                    image = null,
                    request = chain.request,
                    throwable = IllegalArgumentException("Refusing to load a non-local media URI as a thumbnail"),
                )
            }
            return chain.proceed()
        }

        private fun isLocalThumbnailData(data: Any?): Boolean = when (data) {
            is CoilUri -> isLocalThumbnailScheme(data.scheme)
            is AndroidUri -> isLocalThumbnailUri(data)
            is String -> isLocalThumbnailUri(runCatching { data.toUri() }.getOrNull())
            is java.net.URL -> false
            else -> false
        }
    }
}
