package dev.gyro.core.data.thumbnail

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.NetworkFetcher
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/**
 * Coil [ImageLoader] for remote image thumbnails (e.g. OpenList `thumb` URLs).
 *
 * Network access is registered explicitly here through [BoundedOkHttpNetworkClient] and nowhere
 * else. [VideoThumbnailLoader] has no network fetcher, so local video frames and remote images
 * cannot leak into each other's pipeline.
 */
object RemoteThumbnailLoader {
    private const val MAX_MEMORY_CACHE_PERCENT = 0.06
    private const val MAX_DISK_CACHE_BYTES = 32L * 1024L * 1024L
    private const val DISK_CACHE_DIR_NAME = "coil3_remote_image_cache"
    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 15L

    @Volatile
    private var instance: ImageLoader? = null

    @Volatile
    private var defaultCallFactory: Call.Factory? = null

    fun get(context: Context): ImageLoader {
        val appContext = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: buildLoader(
                appContext = appContext,
                callFactory = sharedCallFactory(),
                useDiskCache = true,
            ).also { instance = it }
        }
    }

    /**
     * Loader backed by a caller-supplied client (e.g. the self-signed TLS client for a remote
     * source). Memory-cache only so it never opens a second [DiskCache] on the shared directory.
     */
    fun create(context: Context, callFactory: Call.Factory): ImageLoader =
        buildLoader(
            appContext = context.applicationContext,
            callFactory = callFactory,
            useDiskCache = false,
        )

    private fun sharedCallFactory(): Call.Factory =
        defaultCallFactory ?: synchronized(this) {
            defaultCallFactory ?: OkHttpClient.Builder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
                .also { defaultCallFactory = it }
        }

    private fun buildLoader(
        appContext: Context,
        callFactory: Call.Factory,
        useDiskCache: Boolean,
    ): ImageLoader = ImageLoader.Builder(appContext)
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(appContext, MAX_MEMORY_CACHE_PERCENT)
                .build()
        }
        .apply {
            if (useDiskCache) {
                diskCache {
                    DiskCache.Builder()
                        .directory(appContext.cacheDir.resolve(DISK_CACHE_DIR_NAME).toOkioPath())
                        .maxSizeBytes(MAX_DISK_CACHE_BYTES)
                        .build()
                }
            } else {
                diskCache(null)
            }
        }
        .components {
            add(
                NetworkFetcher.Factory(
                    networkClient = { BoundedOkHttpNetworkClient(callFactory) },
                ),
            )
        }
        .build()
}
