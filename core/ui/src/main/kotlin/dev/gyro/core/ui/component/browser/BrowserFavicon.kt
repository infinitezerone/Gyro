package dev.gyro.core.ui.component.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.absoluteValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Local-only disk + memory cache for website favicons captured directly from WebView's
 * `WebChromeClient.onReceivedIcon`. Avoids extra network fetches and third-party favicon relays.
 */
object BrowserFaviconCache {
    private const val CACHE_DIR_NAME = "browser_favicons"
    private const val MAX_ICON_PX = 96
    private const val MAX_MEMORY_ENTRIES = 64

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "gyro-favicon-io").apply { isDaemon = true }
    }
    private val memoryCache = LruCache<String, ImageBitmap>(MAX_MEMORY_ENTRIES)
    private val _revision = MutableStateFlow(0)
    internal val revision: StateFlow<Int> = _revision.asStateFlow()

    fun normalizeHost(rawHost: String): String =
        rawHost.trim().lowercase(Locale.ROOT).removePrefix("www.")

    internal fun cacheFileName(normalizedHost: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizedHost.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append("0123456789abcdef"[value ushr 4])
                append("0123456789abcdef"[value and 0x0F])
            }
        }
        return "$hex.png"
    }

    /**
     * Copies/scales [icon] synchronously (WebView may recycle the source bitmap after the callback)
     * and persists it asynchronously to disk.
     */
    fun saveAsync(context: Context, rawHost: String, icon: Bitmap?) {
        val host = normalizeHost(rawHost)
        if (host.isEmpty() || icon == null || icon.isRecycled) return
        if (icon.width <= 0 || icon.height <= 0) return
        val appContext = context.applicationContext
        val copy = runCatching { copyScaled(icon) }.getOrNull() ?: return
        val imageBitmap = runCatching { copy.asImageBitmap() }.getOrNull()
        if (imageBitmap != null) {
            memoryCache.put(host, imageBitmap)
            _revision.value += 1
        }
        ioExecutor.execute {
            runCatching {
                val dir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
                val target = File(dir, cacheFileName(host))
                val temp = File(dir, "${target.name}.tmp")
                FileOutputStream(temp).use { out ->
                    copy.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
            }
        }
    }

    fun getMemoryCached(rawHost: String): ImageBitmap? {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return null
        return memoryCache.get(host)
    }

    suspend fun load(context: Context, rawHost: String): ImageBitmap? {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return null
        memoryCache.get(host)?.let { return it }
        val appContext = context.applicationContext
        return suspendCancellableCoroutine { cont ->
            ioExecutor.execute {
                val file = File(File(appContext.cacheDir, CACHE_DIR_NAME), cacheFileName(host))
                val loaded = if (file.isFile && file.length() > 0L) {
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }
                        .getOrNull()
                        ?.asImageBitmap()
                        ?.also { memoryCache.put(host, it) }
                } else {
                    null
                }
                if (cont.isActive) {
                    cont.resume(loaded)
                }
            }
        }
    }

    private fun copyScaled(source: Bitmap): Bitmap {
        val maxSide = maxOf(source.width, source.height)
        return if (maxSide > MAX_ICON_PX) {
            val scale = MAX_ICON_PX.toFloat() / maxSide.toFloat()
            val targetW = (source.width * scale).toInt().coerceAtLeast(1)
            val targetH = (source.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
    }
}

/**
 * Displays the cached website favicon for [host], falling back to a deterministic colored monogram
 * when no icon has been captured yet.
 */
@Composable
fun BrowserFavicon(
    host: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    val context = LocalContext.current
    val cleanHost = remember(host) { BrowserFaviconCache.normalizeHost(host) }
    val revision by BrowserFaviconCache.revision.collectAsState()
    var favicon by remember(cleanHost) {
        mutableStateOf(BrowserFaviconCache.getMemoryCached(cleanHost))
    }

    LaunchedEffect(cleanHost, revision) {
        if (cleanHost.isEmpty()) {
            favicon = null
            return@LaunchedEffect
        }
        val latest = BrowserFaviconCache.getMemoryCached(cleanHost)
        if (latest != null) {
            favicon = latest
        } else if (favicon == null) {
            favicon = BrowserFaviconCache.load(context, cleanHost)
        }
    }

    val loadedIcon = favicon
    val cornerShape = RoundedCornerShape(size * 0.28f)
    if (loadedIcon != null) {
        Box(
            modifier = modifier
                .size(size)
                .clip(cornerShape)
                .background(GyroColors.PanelCardElevated),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = loadedIcon,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(size)
                    .padding(size * 0.14f)
                    .clip(RoundedCornerShape(size * 0.18f)),
            )
        }
    } else {
        BrowserHostMonogramBadge(
            cleanHost = cleanHost,
            size = size,
            cornerShape = cornerShape,
            modifier = modifier,
        )
    }
}

@Composable
private fun BrowserHostMonogramBadge(
    cleanHost: String,
    size: Dp,
    cornerShape: RoundedCornerShape,
    modifier: Modifier = Modifier,
) {
    val initial = cleanHost.firstOrNull { it.isLetterOrDigit() }
        ?.uppercaseChar()
        ?.toString()

    val palette = listOf(
        GyroColors.Primary to GyroColors.PrimaryLight,
        GyroColors.AccentGreenStrong to GyroColors.AccentGreenStrong,
        GyroColors.Secondary to GyroColors.Secondary,
    )
    val (bgBase, fgColor) = if (cleanHost.isEmpty()) {
        GyroColors.PanelTrack to GyroColors.TextSecondary
    } else {
        palette[cleanHost.hashCode().absoluteValue % palette.size]
    }
    val bgColor = if (cleanHost.isEmpty()) bgBase else bgBase.copy(alpha = 0.14f)

    Box(
        modifier = modifier
            .size(size)
            .clip(cornerShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        if (initial != null) {
            Text(
                text = initial.uppercase(Locale.ROOT),
                style = GyroTypography.ItemTitle,
                fontWeight = FontWeight.Bold,
                color = fgColor,
                maxLines = 1,
            )
        } else {
            Icon(
                imageVector = GyroIcons.Globe,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(size * 0.52f),
            )
        }
    }
}
