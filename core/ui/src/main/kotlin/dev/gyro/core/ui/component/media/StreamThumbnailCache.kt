package dev.gyro.core.ui.component.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Local-only disk + memory thumbnail cache for network streams that were actually played.
 *
 * Captures one frame during playback without making extra network requests or coupling
 * `VideoThumbnailLoader` to a network fetcher. Files live under [CACHE_DIR_NAME] inside `cacheDir`
 * so `ThumbnailCacheBucketProvider` measures and clears them together with other thumbnails.
 */
object StreamThumbnailCache {
    /** Must stay aligned with `ThumbnailCacheBucketProvider.claimedCacheSubdirs`. */
    const val CACHE_DIR_NAME = "stream_thumbnails"
    private const val MAX_WIDTH_PX = 480
    private const val JPEG_QUALITY = 78
    private const val MAX_MEMORY_ENTRIES = 32
    private const val MAX_DISK_FILES = 64

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "gyro-stream-thumb-io").apply { isDaemon = true }
    }
    private val memoryCache = LruCache<String, ImageBitmap>(MAX_MEMORY_ENTRIES)
    private val _revision = MutableStateFlow(0)
    internal val revision: StateFlow<Int> = _revision.asStateFlow()

    internal fun normalizeKey(uriString: String): String = uriString.trim()

    internal fun cacheFileName(uriString: String): String {
        val normalized = normalizeKey(uriString)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append("0123456789abcdef"[value ushr 4])
                append("0123456789abcdef"[value and 0x0F])
            }
        }
        return "$hex.jpg"
    }

    fun getMemoryCached(uriString: String): ImageBitmap? {
        val key = normalizeKey(uriString)
        if (key.isEmpty()) return null
        return memoryCache.get(key)
    }

    /** Checks memory or disk cache without decoding the image. */
    suspend fun hasCached(context: Context, uriString: String): Boolean {
        val key = normalizeKey(uriString)
        if (key.isEmpty()) return false
        if (memoryCache.get(key) != null) return true
        val appContext = context.applicationContext
        return suspendCancellableCoroutine { cont ->
            ioExecutor.execute {
                val file = File(File(appContext.cacheDir, CACHE_DIR_NAME), cacheFileName(key))
                val exists = file.isFile && file.length() > 0L
                if (cont.isActive) {
                    cont.resume(exists)
                }
            }
        }
    }

    /**
     * Scales [source] to at most [MAX_WIDTH_PX] wide, saves it as a small JPEG, updates the memory
     * cache, and recycles [source] once done so callers do not leak large native frame bitmaps.
     */
    fun saveAsync(context: Context, uriString: String, source: Bitmap) {
        val key = normalizeKey(uriString)
        if (key.isEmpty() || source.isRecycled || source.width <= 0 || source.height <= 0) {
            if (!source.isRecycled) source.recycle()
            return
        }
        val appContext = context.applicationContext
        ioExecutor.execute {
            var scaled: Bitmap? = null
            try {
                scaled = downscale(source)
                val dir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
                val target = File(dir, cacheFileName(key))
                val temp = File(dir, "${target.name}.tmp")
                FileOutputStream(temp).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    out.flush()
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                memoryCache.put(key, scaled.asImageBitmap())
                _revision.update { it + 1 }
                pruneOldestFiles(dir)
            } catch (_: Throwable) {
                if (scaled != null && scaled !== source && !scaled.isRecycled) {
                    scaled.recycle()
                }
            } finally {
                if (scaled !== source && !source.isRecycled) {
                    source.recycle()
                }
            }
        }
    }

    suspend fun load(context: Context, uriString: String): ImageBitmap? {
        val key = normalizeKey(uriString)
        if (key.isEmpty()) return null
        memoryCache.get(key)?.let { return it }
        val appContext = context.applicationContext
        return suspendCancellableCoroutine { cont ->
            ioExecutor.execute {
                val file = File(File(appContext.cacheDir, CACHE_DIR_NAME), cacheFileName(key))
                val loaded = if (file.isFile && file.length() > 0L) {
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }
                        .getOrNull()
                        ?.asImageBitmap()
                        ?.also { memoryCache.put(key, it) }
                } else {
                    null
                }
                if (cont.isActive) {
                    cont.resume(loaded)
                }
            }
        }
    }

    private fun downscale(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= MAX_WIDTH_PX) {
            return source.copy(Bitmap.Config.RGB_565, false) ?: source
        }
        val scale = MAX_WIDTH_PX.toFloat() / width.toFloat()
        val targetW = MAX_WIDTH_PX
        val targetH = (height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun pruneOldestFiles(dir: File) {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".jpg") } ?: return
        if (files.size <= MAX_DISK_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_DISK_FILES)
            .forEach { runCatching { it.delete() } }
    }
}

/**
 * Displays a cached playback frame for [uriString], or [fallback] when no frame has been captured yet.
 */
@Composable
fun StreamThumbnailImage(
    uriString: String,
    fallback: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val key = remember(uriString) { StreamThumbnailCache.normalizeKey(uriString) }
    val revision by StreamThumbnailCache.revision.collectAsState()
    var thumbnail by remember(key) {
        mutableStateOf(StreamThumbnailCache.getMemoryCached(key))
    }

    LaunchedEffect(key, revision) {
        if (key.isEmpty()) {
            thumbnail = null
            return@LaunchedEffect
        }
        val cached = StreamThumbnailCache.getMemoryCached(key)
        if (cached != null) {
            thumbnail = cached
        } else if (thumbnail == null) {
            thumbnail = StreamThumbnailCache.load(context, key)
        }
    }

    val loaded = thumbnail
    Box(modifier = modifier) {
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            fallback()
        }
    }
}
