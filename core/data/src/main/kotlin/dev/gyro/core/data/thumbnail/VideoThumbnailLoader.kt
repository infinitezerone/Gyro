package dev.gyro.core.data.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri as AndroidUri
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.asImage
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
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
import java.io.FileOutputStream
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
     * Decodes local file URI videos directly with [MediaMetadataRetriever] instead of relying on
     * Coil's MIME-based [VideoFrameDecoder] routing. This works for extensionless downloads and
     * containers such as MPEG-TS that the Coil video decoder may reject. Decoded frames are also
     * persisted in Coil's disk cache so cold starts do not re-run MediaCodec extraction.
     */
    internal class LocalVideoFileFetcher(
        private val uri: CoilUri,
        private val diskCache: DiskCache?,
    ) : Fetcher {
        override suspend fun fetch(): FetchResult? {
            val path = uri.toAndroidUri().path ?: return null
            val file = File(path)
            if (!file.isFile) return null
            val cacheKey = diskCacheKey(file)
            if (diskCache != null) {
                readFromDiskCache(diskCache, cacheKey)?.let { cached ->
                    return ImageFetchResult(
                        image = cached.asImage(),
                        isSampled = true,
                        dataSource = DataSource.DISK,
                    )
                }
            }
            val bitmap = extractLocalVideoFrame(file) ?: return null
            if (diskCache != null) writeToDiskCache(diskCache, cacheKey, bitmap)
            return ImageFetchResult(
                image = bitmap.asImage(),
                isSampled = true,
                dataSource = DataSource.DISK,
            )
        }

        class Factory : Fetcher.Factory<CoilUri> {
            override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
                if (data.scheme != "file") return null
                return LocalVideoFileFetcher(data, imageLoader.diskCache)
            }
        }

        companion object {
            internal fun diskCacheKey(file: File): String =
                "local_video_thumb:${file.absolutePath}:${file.length()}:${file.lastModified()}"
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

private const val LOCAL_VIDEO_FRAME_PERCENT = 0.1
private const val LOCAL_FRAME_WIDTH = 320
private const val LOCAL_FRAME_HEIGHT = 180
private const val LOCAL_THUMB_JPEG_QUALITY = 82

private fun readFromDiskCache(cache: DiskCache, key: String): Bitmap? = runCatching {
    cache.openSnapshot(key)?.use { snapshot ->
        BitmapFactory.decodeFile(snapshot.data.toFile().absolutePath)
    }
}.getOrNull()

private fun writeToDiskCache(cache: DiskCache, key: String, bitmap: Bitmap) {
    val editor = runCatching { cache.openEditor(key) }.getOrNull() ?: return
    try {
        FileOutputStream(editor.data.toFile()).use { output ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, LOCAL_THUMB_JPEG_QUALITY, output)
        }
        editor.commit()
    } catch (_: Throwable) {
        runCatching { editor.abort() }
    }
}

private fun extractLocalVideoFrame(file: File): Bitmap? =
    LocalTsFrameExtractor.extract(file) ?: extractFrameWithRetriever(file)

private fun extractFrameWithRetriever(file: File): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        val timeUs = if (durationMs > 0L) {
            (durationMs * LOCAL_VIDEO_FRAME_PERCENT * 1000.0).toLong()
        } else {
            0L
        }
        val frame = retriever.getScaledFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            LOCAL_FRAME_WIDTH,
            LOCAL_FRAME_HEIGHT,
        ) ?: retriever.getScaledFrameAtTime(
            0L,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            LOCAL_FRAME_WIDTH,
            LOCAL_FRAME_HEIGHT,
        )
        frame
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
