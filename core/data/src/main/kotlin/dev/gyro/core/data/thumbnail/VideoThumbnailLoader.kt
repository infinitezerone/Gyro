package dev.gyro.core.data.thumbnail

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.video.VideoFrameDecoder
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
                    add(ContentThumbnailFetcher.Factory(appContext))
                    add(VideoFrameDecoder.Factory())
                }
                .build()
                .also { instance = it }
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
