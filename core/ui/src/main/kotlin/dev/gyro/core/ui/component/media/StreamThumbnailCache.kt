package dev.gyro.core.ui.component.media

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import coil3.BitmapImage
import coil3.compose.rememberAsyncImagePainter
import coil3.memory.MemoryCache
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.gyro.core.ui.PortraitAwareBitmapImage
import dev.gyro.core.ui.PortraitAwareThumbnailImage
import dev.gyro.core.ui.RemoteThumbnailLoaderHost
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Coordinates Coil 3 poster prefetching and cache lookups for network streams via
 * [RemoteThumbnailLoaderHost], sharing the global OkHttp pool and Coil memory/disk caches.
 */
object StreamThumbnailCache {
    private const val MAX_WIDTH_PX = 480
    private const val MAX_HEIGHT_PX = 480
    private val FORWARDED_HEADERS = arrayOf("User-Agent", "Referer", "Cookie")

    private val _revision = MutableStateFlow(0)
    internal val revision: StateFlow<Int> = _revision.asStateFlow()

    internal fun normalizeKey(uriString: String): String =
        uriString.trim().substringBefore('#').substringBefore('?')

    internal fun cacheKey(uriString: String): String {
        val normalized = normalizeKey(uriString)
        if (normalized.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("v2:$normalized".toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append("0123456789abcdef"[value ushr 4])
                append("0123456789abcdef"[value and 0x0F])
            }
        }
        return "stream_poster_$hex"
    }

    fun hasMemoryCached(context: Context, uriString: String): Boolean {
        val key = cacheKey(uriString)
        if (key.isEmpty()) return false
        return RemoteThumbnailLoaderHost.get(context).memoryCache?.get(MemoryCache.Key(key)) != null
    }

    /**
     * Prefetches [posterUrl] through Coil 3's [RemoteThumbnailLoaderHost] with anti-hotlink
     * [headers] and stores it under the normalized [streamUri] cache key.
     */
    fun cacheFromUrlAsync(
        context: Context,
        streamUri: String,
        posterUrl: String,
        headers: Map<String, String> = emptyMap(),
    ) {
        val key = cacheKey(streamUri)
        val cleanPosterUrl = posterUrl.trim()
        if (key.isEmpty() || !isHttpUrl(cleanPosterUrl)) return
        val loader = RemoteThumbnailLoaderHost.get(context)
        if (loader.memoryCache?.get(MemoryCache.Key(key)) != null) return
        val request = ImageRequest.Builder(context.applicationContext)
            .data(cleanPosterUrl)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .size(MAX_WIDTH_PX, MAX_HEIGHT_PX)
            .httpHeaders(buildPosterHeaders(headers))
            .listener(
                onSuccess = { _, _ ->
                    _revision.update { it + 1 }
                },
            )
            .build()
        loader.enqueue(request)
    }

    internal fun buildPosterHeaders(headers: Map<String, String>): NetworkHeaders {
        if (headers.isEmpty()) return NetworkHeaders.EMPTY
        val builder = NetworkHeaders.Builder()
        for (targetName in FORWARDED_HEADERS) {
            val value = headers.entries.firstOrNull {
                it.key.equals(targetName, ignoreCase = true)
            }?.value?.trim()
            if (!value.isNullOrEmpty()) {
                builder.set(targetName, value)
            }
        }
        return builder.build()
    }

    internal fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)

    internal const val REQUEST_WIDTH_PX = MAX_WIDTH_PX
    internal const val REQUEST_HEIGHT_PX = MAX_HEIGHT_PX
}

/**
 * Displays a poster image for [uriString] using Coil 3's [RemoteThumbnailLoaderHost] and
 * [PortraitAwareThumbnailImage], falling back to [fallback] when unavailable.
 */
@Composable
fun StreamThumbnailImage(
    uriString: String,
    modifier: Modifier = Modifier,
    posterUrl: String? = null,
    headers: Map<String, String> = emptyMap(),
    fallback: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { RemoteThumbnailLoaderHost.get(context) }
    val key = remember(uriString) { StreamThumbnailCache.cacheKey(uriString) }
    val normalizedUri = remember(uriString) { StreamThumbnailCache.normalizeKey(uriString) }
    val revision by StreamThumbnailCache.revision.collectAsState()

    if (key.isEmpty()) {
        Box(modifier = modifier) {
            fallback()
        }
        return
    }

    val cachedRawBitmap: Bitmap? = remember(imageLoader, key, revision) {
        val cache = imageLoader.memoryCache ?: return@remember null
        val entry = cache[MemoryCache.Key(key)]
            ?: cache.keys.firstOrNull { it.key == key }?.let { cache[it] }
        (entry?.image as? BitmapImage)?.bitmap
    }
    if (cachedRawBitmap != null) {
        PortraitAwareBitmapImage(
            rawBitmap = cachedRawBitmap,
            contentDescription = null,
            modifier = modifier,
        )
        return
    }

    val cleanPosterUrl = posterUrl?.trim().orEmpty()
    val hasDirectPoster = StreamThumbnailCache.isHttpUrl(cleanPosterUrl)
    val request = if (hasDirectPoster) {
        remember(context, cleanPosterUrl, key, headers) {
            ImageRequest.Builder(context)
                .data(cleanPosterUrl)
                .memoryCacheKey(key)
                .diskCacheKey(key)
                .placeholderMemoryCacheKey(key)
                .size(StreamThumbnailCache.REQUEST_WIDTH_PX, StreamThumbnailCache.REQUEST_HEIGHT_PX)
                .httpHeaders(StreamThumbnailCache.buildPosterHeaders(headers))
                .crossfade(true)
                .build()
        }
    } else {
        remember(context, normalizedUri, key, revision) {
            ImageRequest.Builder(context)
                .data(normalizedUri)
                .memoryCacheKey(key)
                .diskCacheKey(key)
                .placeholderMemoryCacheKey(key)
                .networkCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.READ_ONLY)
                .size(StreamThumbnailCache.REQUEST_WIDTH_PX, StreamThumbnailCache.REQUEST_HEIGHT_PX)
                .crossfade(true)
                .build()
        }
    }

    Box(modifier = modifier) {
        fallback()
        PortraitAwareThumbnailImage(
            painter = rememberAsyncImagePainter(model = request, imageLoader = imageLoader),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
