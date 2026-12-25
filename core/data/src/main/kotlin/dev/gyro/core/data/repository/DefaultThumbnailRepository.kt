package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.thumbnail.LocalThumbnailLoader
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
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

/**
 * Thread-safe, main-safe implementation of [ThumbnailRepository] using injected
 * [GyroDispatchers.IO] dispatcher.
 *
 * - Seekbar scrubbing frames ([getThumbnail]) reuse a single [MediaMetadataRetriever] + 16 MB LRU cache.
 * - Static artwork covers ([getArtwork]) delegate to the process-wide Coil 3 [VideoThumbnailLoader]
 *   so library thumbnails, player posters, and notification artwork share one cache & pipeline.
 */
@Singleton
class DefaultThumbnailRepository internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val imageLoaderProvider: (Context) -> ImageLoader,
) : ThumbnailRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        @LocalThumbnailLoader localImageLoader: ImageLoader,
    ) : this(context, scope, ioDispatcher, { localImageLoader })

    constructor(
        context: Context,
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher,
    ) : this(context, scope, ioDispatcher, VideoThumbnailLoader::get)

    private val mutex = Mutex()
    private var currentUri: Uri? = null
    private var retriever: MediaMetadataRetriever? = null

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (if (value.isRecycled) 0 else value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    override suspend fun getThumbnail(uri: Uri?, timeMs: Long): Bitmap? {
        if (uri == null || !isLocalThumbnailUri(uri)) return null
        val bucketedMs = (timeMs.coerceAtLeast(0L) / 1000L) * 1000L
        val key = "${uri}_$bucketedMs"
        cache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
            cache.remove(key)
        }

        return withContext(ioDispatcher) {
            mutex.withLock {
                coroutineContext.ensureActive()
                cache.get(key)?.takeIf { !it.isRecycled }?.let { return@withLock it }

                runCatching {
                    if (currentUri != uri || retriever == null) {
                        if (currentUri != null && currentUri != uri) {
                            cache.evictAll()
                        }
                        releaseRetrieverLocked()
                        val fresh = MediaMetadataRetriever()
                        try {
                            configureDataSource(fresh, uri)
                        } catch (t: Throwable) {
                            runCatching { fresh.release() }
                            throw t
                        }
                        retriever = fresh
                        currentUri = uri
                    }
                    val mmr = retriever ?: return@withLock null
                    coroutineContext.ensureActive()
                    val timeUs = bucketedMs * 1000L
                    val bitmap = mmr.getScaledFrameAtTime(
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
                    if (bitmap != null) {
                        cache.put(key, bitmap)
                    }
                    bitmap
                }.getOrNull()
            }
        }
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

    override fun release() {
        cache.evictAll()
        if (mutex.tryLock()) {
            try {
                releaseRetrieverLocked()
            } finally {
                mutex.unlock()
            }
        } else {
            scope.launch(ioDispatcher) {
                mutex.withLock {
                    releaseRetrieverLocked()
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
        currentUri = null
    }
}
