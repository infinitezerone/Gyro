package dev.gyro.core.data.thumbnail

import android.content.Context
import android.net.Uri as AndroidUri
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.video.VideoFrameDecoder
import dev.gyro.core.data.repository.isNetworkStreamScheme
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
                    add(NetworkStreamGuardInterceptor)
                    add(ContentThumbnailFetcher.Factory(appContext))
                    add(VideoFrameDecoder.Factory())
                }
                .build()
                .also { instance = it }
        }
    }

    /**
     * Short-circuits remote stream URIs before Coil's auto-registered network fetcher can download
     * an entire video to look for a frame. Library rows, history entries, playlist rows, the player
     * poster layer and notification artwork all funnel through this loader with the media URI.
     */
    private object NetworkStreamGuardInterceptor : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            if (isNetworkStreamData(chain.request.data)) {
                return ErrorResult(
                    image = null,
                    request = chain.request,
                    throwable = IllegalArgumentException("Refusing to fetch a network media stream as an image"),
                )
            }
            return chain.proceed()
        }

        private fun isNetworkStreamData(data: Any?): Boolean = when (data) {
            is CoilUri -> isNetworkStreamScheme(data.scheme)
            is AndroidUri -> isNetworkStreamScheme(data.scheme)
            is String -> isNetworkStreamScheme(AndroidUri.parse(data).scheme)
            is java.net.URL -> isNetworkStreamScheme(data.protocol)
            else -> false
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
