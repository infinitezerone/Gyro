package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.media.StreamPosterKey
import dev.gyro.core.data.thumbnail.FilmstripDiskCache
import dev.gyro.core.data.thumbnail.LocalThumbnailLoader
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoader
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoaderQualifier
import dev.gyro.core.data.thumbnail.ThumbnailDiskCache
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.data.thumbnail.isNativeFirstVideoFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

private const val THUMBNAIL_WIDTH = 240
private const val THUMBNAIL_HEIGHT = 136
private const val MAX_CACHE_KB = 16 * 1024
private const val MAX_FAILED_BUCKETS = 256
private val POSTER_FORWARDED_HEADERS = arrayOf("User-Agent", "Referer", "Cookie")

/**
 * Thread-safe, main-safe implementation of [ThumbnailRepository] using injected
 * [GyroDispatchers.IO] dispatcher.
 *
 * - Seekbar scrubbing frames ([getThumbnail]) check memory cache and shared disk cache first, then
 *   reuse a single [MediaMetadataRetriever] and/or the cached native FFmpeg frame extractor session.
 *   Containers unsupported by `MediaMetadataRetriever` (`.m3u8`, `.ts`, etc.) route straight to
 *   native FFmpeg, and other local files fall back to native FFmpeg if MMR returns `null`.
 * - Static artwork covers ([getArtwork]) delegate to the process-wide Coil 3 [VideoThumbnailLoader]
 *   so library thumbnails, player posters, and notification artwork share one cache & pipeline.
 */
@Singleton
class DefaultThumbnailRepository internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val imageLoaderProvider: (Context) -> ImageLoader,
    private val remoteImageLoaderProvider: (Context) -> ImageLoader = RemoteThumbnailLoader::get,
    private val filmstripDiskCacheProvider: () -> DiskCache? = { null },
    private val nativeFrameExtractor: (File, Long, Int, Int) -> Bitmap? = VideoThumbnailLoader::extractNativeFrameAt,
    private val nativeFrameReleaser: () -> Unit = VideoThumbnailLoader::releaseNativeFrameExtractor,
) : ThumbnailRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        @LocalThumbnailLoader localImageLoader: ImageLoader,
        @RemoteThumbnailLoaderQualifier remoteImageLoader: ImageLoader,
        @FilmstripDiskCache filmstripDiskCache: DiskCache,
    ) : this(
        context = context,
        scope = scope,
        ioDispatcher = ioDispatcher,
        imageLoaderProvider = { localImageLoader },
        remoteImageLoaderProvider = { remoteImageLoader },
        filmstripDiskCacheProvider = { filmstripDiskCache },
    )

    constructor(
        context: Context,
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher,
    ) : this(context, scope, ioDispatcher, VideoThumbnailLoader::get)

    private val mutex = Mutex()
    private var currentUri: Uri? = null
    private var retriever: MediaMetadataRetriever? = null
    private val failedBuckets = LinkedHashSet<String>()

    private val cache = BitmapMemoryCache(MAX_CACHE_KB)

    private fun bucketTimeMs(timeMs: Long): Long =
        (timeMs.coerceAtLeast(0L) / 1000L) * 1000L

    private fun memoryKey(uri: Uri, bucketedMs: Long): String =
        "${uri}_$bucketedMs"

    override fun peekThumbnail(uri: Uri?, timeMs: Long): Bitmap? {
        if (uri == null || !isLocalThumbnailUri(uri)) return null
        val key = memoryKey(uri, bucketTimeMs(timeMs))
        val cached = cache.get(key) ?: return null
        if (!cached.isRecycled) return cached
        cache.remove(key)
        return null
    }

    override suspend fun getThumbnail(uri: Uri?, timeMs: Long): Bitmap? {
        if (uri == null || !isLocalThumbnailUri(uri)) return null
        val bucketedMs = bucketTimeMs(timeMs)
        val key = memoryKey(uri, bucketedMs)
        cache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
            cache.remove(key)
        }

        return withContext(ioDispatcher) {
            val localFile = resolveLocalFile(uri)
            val diskKey = localFile?.let {
                ThumbnailDiskCache.filmstripKey(it, bucketedMs, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
            }
            val diskCache = safeDiskCache()
            if (diskKey != null) {
                ThumbnailDiskCache.read(diskCache, diskKey)?.let { cached ->
                    cache.put(key, cached)
                    return@withContext cached
                }
            }

            mutex.withLock {
                coroutineContext.ensureActive()
                cache.get(key)?.takeIf { !it.isRecycled }?.let { return@withLock it }
                if (currentUri == uri && key in failedBuckets) return@withLock null

                if (currentUri != uri) {
                    if (currentUri != null) {
                        cache.evictAll()
                        nativeFrameReleaser()
                    }
                    failedBuckets.clear()
                    releaseRetrieverLocked()
                    currentUri = uri
                }

                val bitmap = extractFilmstripFrame(uri, localFile, bucketedMs)
                if (bitmap != null) {
                    cache.put(key, bitmap)
                    if (diskKey != null) {
                        ThumbnailDiskCache.write(diskCache, diskKey, bitmap)
                    }
                } else {
                    rememberFailedBucketLocked(key)
                }
                bitmap
            }
        }
    }

    private suspend fun extractFilmstripFrame(
        uri: Uri,
        localFile: File?,
        bucketedMs: Long,
    ): Bitmap? {
        val preferNative = localFile != null && isNativeFirstVideoFile(localFile)
        if (preferNative) {
            coroutineContext.ensureActive()
            nativeFrameExtractor(localFile, bucketedMs, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
                ?.let { return it }
            coroutineContext.ensureActive()
            return extractWithRetrieverLocked(uri, bucketedMs)
        }

        coroutineContext.ensureActive()
        extractWithRetrieverLocked(uri, bucketedMs)?.let { return it }
        if (localFile != null) {
            coroutineContext.ensureActive()
            return nativeFrameExtractor(localFile, bucketedMs, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
        }
        return null
    }

    private fun extractWithRetrieverLocked(uri: Uri, bucketedMs: Long): Bitmap? =
        runCatching {
            val mmr = ensureRetrieverLocked(uri) ?: return null
            val timeUs = bucketedMs * 1000L
            mmr.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                THUMBNAIL_WIDTH,
                THUMBNAIL_HEIGHT,
            ) ?: mmr.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                THUMBNAIL_WIDTH,
                THUMBNAIL_HEIGHT,
            )
        }.getOrNull()

    private fun ensureRetrieverLocked(uri: Uri): MediaMetadataRetriever? {
        retriever?.let { return it }
        val fresh = MediaMetadataRetriever()
        try {
            configureDataSource(fresh, uri)
        } catch (t: Throwable) {
            runCatching { fresh.release() }
            throw t
        }
        retriever = fresh
        return fresh
    }

    private fun resolveLocalFile(uri: Uri): File? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == ContentResolver.SCHEME_ANDROID_RESOURCE) {
            return null
        }
        val path = uri.path ?: return null
        val file = File(path)
        return if (file.isFile) file else null
    }

    private fun safeDiskCache(): DiskCache? =
        runCatching { filmstripDiskCacheProvider() }.getOrNull()

    private fun rememberFailedBucketLocked(key: String) {
        if (failedBuckets.size >= MAX_FAILED_BUCKETS) {
            val iterator = failedBuckets.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        failedBuckets.add(key)
    }

    override suspend fun getArtwork(uri: Uri?, width: Int, height: Int): Bitmap? {
        if (uri == null || width <= 0 || height <= 0) return null
        // Remote streams have no locally decodable frame: handing one to Coil makes its network
        // fetcher download the entire video through the image pipeline and exhaust the heap.
        if (!isLocalThumbnailUri(uri)) return null
        return withContext(ioDispatcher) {
            coroutineContext.ensureActive()
            try {
                val request = ImageRequest.Builder(context)
                    .data(uri)
                    .size(width, height)
                    .build()
                when (val result = imageLoaderProvider(context).execute(request)) {
                    is SuccessResult -> result.image.toBitmap()
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    override suspend fun getStreamArtwork(
        streamUri: String?,
        posterUrl: String?,
        headers: Map<String, String>,
        width: Int,
        height: Int,
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val cacheKey = StreamPosterKey.of(streamUri.orEmpty())
        val normalizedStreamUri = StreamPosterKey.normalize(streamUri.orEmpty())
        if (cacheKey.isEmpty()) return null
        val cleanPosterUrl = posterUrl?.trim().orEmpty()
        val hasDirectPoster = cleanPosterUrl.startsWith("http://", ignoreCase = true) ||
            cleanPosterUrl.startsWith("https://", ignoreCase = true)
        if (!hasDirectPoster && normalizedStreamUri.isEmpty()) return null
        return withContext(ioDispatcher) {
            coroutineContext.ensureActive()
            try {
                val requestBuilder = if (hasDirectPoster) {
                    ImageRequest.Builder(context)
                        .data(cleanPosterUrl)
                        .memoryCacheKey(cacheKey)
                        .diskCacheKey(cacheKey)
                        .size(width, height)
                        .apply {
                            buildPosterHeaders(headers)?.let { httpHeaders(it) }
                        }
                } else {
                    // Cache-only lookup: the stream URI is a video, never fetched as an image.
                    ImageRequest.Builder(context)
                        .data(normalizedStreamUri)
                        .memoryCacheKey(cacheKey)
                        .diskCacheKey(cacheKey)
                        .networkCachePolicy(CachePolicy.DISABLED)
                        .diskCachePolicy(CachePolicy.READ_ONLY)
                        .size(width, height)
                }
                when (val result = remoteImageLoaderProvider(context).execute(requestBuilder.build())) {
                    is SuccessResult -> result.image.toBitmap()
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun buildPosterHeaders(headers: Map<String, String>): NetworkHeaders? {
        if (headers.isEmpty()) return null
        val builder = NetworkHeaders.Builder()
        var hasAny = false
        for (targetName in POSTER_FORWARDED_HEADERS) {
            val value = headers.entries.firstOrNull {
                it.key.equals(targetName, ignoreCase = true)
            }?.value?.trim()
            if (!value.isNullOrEmpty()) {
                builder.set(targetName, value)
                hasAny = true
            }
        }
        return if (hasAny) builder.build() else null
    }

    override fun release() {
        cache.evictAll()
        if (mutex.tryLock()) {
            try {
                failedBuckets.clear()
                releaseRetrieverLocked()
                currentUri = null
                nativeFrameReleaser()
            } finally {
                mutex.unlock()
            }
        } else {
            scope.launch(ioDispatcher) {
                mutex.withLock {
                    failedBuckets.clear()
                    releaseRetrieverLocked()
                    currentUri = null
                    nativeFrameReleaser()
                    cache.evictAll()
                }
            }
        }
    }

    private fun configureDataSource(mmr: MediaMetadataRetriever, uri: Uri) {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == ContentResolver.SCHEME_ANDROID_RESOURCE) {
            mmr.setDataSource(context, uri)
        } else {
            val path = uri.path
            if (path != null && File(path).exists()) {
                mmr.setDataSource(path)
            } else {
                mmr.setDataSource(context, uri)
            }
        }
    }

    private fun releaseRetrieverLocked() {
        runCatching { retriever?.release() }
        retriever = null
    }
}

/** Thread-safe byte-bounded LRU cache that behaves identically on Android and JVM unit tests. */
private class BitmapMemoryCache(private val maxSizeKb: Int) {
    private val map = LinkedHashMap<String, Bitmap>(16, 0.75f, true)
    private var sizeKb = 0

    @Synchronized
    fun get(key: String): Bitmap? = map[key]

    @Synchronized
    fun put(key: String, bitmap: Bitmap) {
        val entryKb = sizeOfKb(bitmap)
        val previous = map.put(key, bitmap)
        if (previous != null) {
            sizeKb -= sizeOfKb(previous)
        }
        sizeKb += entryKb
        trimToSize()
    }

    @Synchronized
    fun remove(key: String) {
        val removed = map.remove(key) ?: return
        sizeKb -= sizeOfKb(removed)
    }

    @Synchronized
    fun evictAll() {
        map.clear()
        sizeKb = 0
    }

    private fun trimToSize() {
        val iterator = map.entries.iterator()
        while (sizeKb > maxSizeKb && iterator.hasNext()) {
            val eldest = iterator.next()
            sizeKb -= sizeOfKb(eldest.value)
            iterator.remove()
        }
    }

    private fun sizeOfKb(bitmap: Bitmap): Int =
        (if (bitmap.isRecycled) 0 else bitmap.allocationByteCount / 1024).coerceAtLeast(1)
}
