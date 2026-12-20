package dev.gyro.core.data.thumbnail

import android.content.Context
import android.net.Uri as AndroidUri
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.Options
import coil3.toAndroidUri
import coil3.video.VideoFrameDecoder
import dev.gyro.core.data.repository.isLocalThumbnailScheme
import dev.gyro.core.data.repository.isLocalThumbnailUri
import java.io.File
import okio.Path.Companion.toOkioPath
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Process-level Coil 3 [ImageLoader] shared across library grids, the player poster layer, and
 * media notification artwork:
 *
 * 1. [ContentThumbnailFetcher] fetches pre-rendered system thumbnails (MediaStore and SAF) in
 *    milliseconds with zero [android.media.MediaMetadataRetriever] overhead.
 * 2. [VideoFrameDecoder] serves as a reliable fallback when system thumbnails are unavailable,
 *    with bounded low-priority concurrency and capped memory cache so rapid flinging across large
 *    folder libraries cannot exhaust codec, thread, or heap budgets.
 */
object VideoThumbnailLoader {
    private const val MAX_MEMORY_CACHE_PERCENT = 0.12
    private const val MAX_DISK_CACHE_BYTES = 64L * 1024L * 1024L
    private const val DISK_CACHE_DIR_NAME = "coil3_disk_cache"
    private const val MAX_CONCURRENT_FETCHERS = 6
    private const val MAX_CONCURRENT_DECODERS = 2
    private const val IDLE_THREAD_KEEP_ALIVE_SECONDS = 30L

    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        val appContext = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: ImageLoader.Builder(appContext)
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
                .fetcherCoroutineContext(newBoundedDispatcher("gyro-thumb-fetch", MAX_CONCURRENT_FETCHERS))
                .decoderCoroutineContext(newBoundedDispatcher("gyro-thumb-decode", MAX_CONCURRENT_DECODERS))
                .components {
                    add(LocalOnlyGuardInterceptor)
                    add(ContentThumbnailFetcher.Factory(appContext))
                    add(LocalVideoFileFetcher.Factory())
                    add(VideoFrameDecoder.Factory())
                }
                .build()
                .also { instance = it }
        }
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
            is String -> isLocalThumbnailUri(runCatching { AndroidUri.parse(data) }.getOrNull())
            is java.net.URL -> false
            else -> false
        }
    }

    /**
     * Serves local file URI videos with an explicit video MIME type so [VideoFrameDecoder] can
     * extract a frame even when the file name has no extension (for example direct-link downloads
     * saved as `download`).
     */
    internal class LocalVideoFileFetcher(
        private val uri: CoilUri,
        private val options: Options,
    ) : Fetcher {
        override suspend fun fetch(): FetchResult? {
            val path = uri.toAndroidUri().path ?: return null
            val file = File(path)
            if (!file.isFile) return null
            return SourceFetchResult(
                source = ImageSource(file.toOkioPath(), options.fileSystem),
                dataSource = DataSource.DISK,
                mimeType = "video/*",
            )
        }

        class Factory : Fetcher.Factory<CoilUri> {
            override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
                if (data.scheme != "file") return null
                return LocalVideoFileFetcher(data, options)
            }
        }
    }

    private fun newBoundedDispatcher(namePrefix: String, maxThreads: Int): CoroutineDispatcher {
        val nextId = AtomicInteger(1)
        val executor = ThreadPoolExecutor(
            maxThreads,
            maxThreads,
            IDLE_THREAD_KEEP_ALIVE_SECONDS,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
            ThreadFactory { runnable ->
                Thread(runnable, "$namePrefix-${nextId.getAndIncrement()}").apply {
                    isDaemon = true
                    priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
                }
            },
        ).apply {
            allowCoreThreadTimeOut(true)
        }
        return executor.asCoroutineDispatcher()
    }
}
