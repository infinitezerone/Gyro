package dev.gyro.core.data.thumbnail

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.NetworkFetcher
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.Call
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/**
 * Coil [ImageLoader] for remote image thumbnails (e.g. OpenList `thumb` URLs).
 *
 * Network access is registered explicitly here through [BoundedOkHttpNetworkClient] and nowhere
 * else. [VideoThumbnailLoader] has no network fetcher, so local video frames and remote images
 * cannot leak into each other's pipeline.
 *
 * In production the default instance and its [OkHttpClient] are constructed by Hilt via
 * [ThumbnailModule] and installed from `GyroApplication`.
 */
object RemoteThumbnailLoader {
    private const val MAX_MEMORY_CACHE_PERCENT = 0.06
    private const val MAX_DISK_CACHE_BYTES = 32L * 1024L * 1024L
    private const val DISK_CACHE_DIR_NAME = "coil3_remote_image_cache"
    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 15L

    @Volatile
    private var installedLoader: ImageLoader? = null

    @Volatile
    private var installedHttpClient: OkHttpClient? = null

    fun install(imageLoader: ImageLoader, httpClient: OkHttpClient) {
        installedLoader = imageLoader
        installedHttpClient = httpClient
    }

    fun get(context: Context): ImageLoader {
        installedLoader?.let { return it }
        val appContext = context.applicationContext
        return synchronized(this) {
            installedLoader ?: build(
                appContext = appContext,
                callFactory = sharedHttpClient(),
                useDiskCache = true,
            ).also { installedLoader = it }
        }
    }

    /**
     * Memory-cache-only loader that accepts self-signed TLS certificates while reusing the shared
     * [OkHttpClient] connection pool, dispatcher, and timeout configuration.
     */
    fun createSelfSigned(context: Context): ImageLoader {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustAll), SecureRandom())
        }
        val client = sharedHttpClient().newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .build()
        return build(
            appContext = context.applicationContext,
            callFactory = client,
            useDiskCache = false,
        )
    }

    /**
     * Loader backed by a caller-supplied client. Memory-cache only so it never opens a second
     * [DiskCache] on the shared directory.
     */
    fun create(context: Context, callFactory: Call.Factory): ImageLoader =
        build(
            appContext = context.applicationContext,
            callFactory = callFactory,
            useDiskCache = false,
        )

    fun newDefaultHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

    private fun sharedHttpClient(): OkHttpClient =
        installedHttpClient ?: synchronized(this) {
            installedHttpClient ?: newDefaultHttpClient().also { installedHttpClient = it }
        }

    fun build(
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
