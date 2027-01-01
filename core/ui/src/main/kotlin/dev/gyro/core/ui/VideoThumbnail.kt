package dev.gyro.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.core.graphics.scale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.video.videoFramePercent
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors

object VideoThumbnailDefaults {
    const val DEFAULT_WIDTH = 320
    const val DEFAULT_HEIGHT = 180
}

/**
 * Registry that lets `:app` supply the local-only Coil 3 [ImageLoader] without coupling
 * `:core:ui` to `:core:data`. Falls back to [SingletonImageLoader] in previews and isolated tests.
 */
object VideoThumbnailLoaderHost {
    @Volatile
    private var provider: ((Context) -> ImageLoader)? = null

    fun install(loaderProvider: (Context) -> ImageLoader) {
        provider = loaderProvider
    }

    fun get(context: Context): ImageLoader =
        provider?.invoke(context) ?: SingletonImageLoader.get(context)
}

/**
 * Registry that lets `:app` supply the network-enabled Coil 3 [ImageLoader] without coupling
 * `:core:ui` to `:core:data`. Falls back to [SingletonImageLoader] in previews and isolated tests.
 */
object RemoteThumbnailLoaderHost {
    @Volatile
    private var provider: ((Context) -> ImageLoader)? = null

    fun install(loaderProvider: (Context) -> ImageLoader) {
        provider = loaderProvider
    }

    fun get(context: Context): ImageLoader =
        provider?.invoke(context) ?: SingletonImageLoader.get(context)
}

private const val VIDEO_FRAME_PERCENT = 0.1
private const val AMBIENT_GRID_SIZE = 8
private const val AMBIENT_EDGE_SPAN = 3
private const val AMBIENT_SATURATION_BOOST = 1.15f
private const val AMBIENT_MAX_SATURATION = 0.82f
private const val AMBIENT_INNER_VALUE_SCALE = 0.72f
private const val AMBIENT_INNER_VALUE_MIN = 0.18f
private const val AMBIENT_INNER_VALUE_MAX = 0.54f
private const val AMBIENT_OUTER_VALUE_SCALE = 0.42f
private const val AMBIENT_OUTER_VALUE_MIN = 0.10f
private const val AMBIENT_OUTER_VALUE_MAX = 0.32f
private const val AMBIENT_VERTICAL_TINT_ALPHA = 0.28f
private const val AMBIENT_STOP_LEFT_INNER = 0.33f
private const val AMBIENT_STOP_RIGHT_INNER = 0.67f
private const val CHANNEL_MASK = 0xFF
private const val SHIFT_RED = 16
private const val SHIFT_GREEN = 8

private data class PortraitAmbientPalette(
    val leftOuter: Color,
    val leftInner: Color,
    val rightInner: Color,
    val rightOuter: Color,
    val topTint: Color,
    val bottomTint: Color,
)

private fun isPortraitSize(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && width < height

private fun averageRegionRgb(
    pixels: IntArray,
    cols: IntRange,
    rows: IntRange,
): Int {
    var sumR = 0
    var sumG = 0
    var sumB = 0
    var count = 0
    for (y in rows) {
        val rowOffset = y * AMBIENT_GRID_SIZE
        for (x in cols) {
            val px = pixels[rowOffset + x]
            sumR += (px shr SHIFT_RED) and CHANNEL_MASK
            sumG += (px shr SHIFT_GREEN) and CHANNEL_MASK
            sumB += px and CHANNEL_MASK
            count++
        }
    }
    if (count == 0) return AndroidColor.BLACK
    return AndroidColor.rgb(sumR / count, sumG / count, sumB / count)
}

private fun toAmbientColor(
    avgRgb: Int,
    valueScale: Float,
    valueMin: Float,
    valueMax: Float,
    alpha: Float = 1f,
): Color {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(avgRgb, hsv)
    hsv[1] = (hsv[1] * AMBIENT_SATURATION_BOOST).coerceIn(0f, AMBIENT_MAX_SATURATION)
    hsv[2] = (hsv[2] * valueScale).coerceIn(valueMin, valueMax)
    val argb = AndroidColor.HSVToColor(hsv)
    return Color(argb).copy(alpha = alpha)
}

private fun extractAmbientPalette(src: Bitmap): PortraitAmbientPalette? {
    if (src.width <= 0 || src.height <= 0) return null
    return runCatching {
        val tempCopy = if (src.config == Bitmap.Config.HARDWARE) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            null
        }
        val softwareSrc = tempCopy ?: src
        val scaled = try {
            softwareSrc.scale(AMBIENT_GRID_SIZE, AMBIENT_GRID_SIZE)
        } finally {
            tempCopy?.recycle()
        }
        val pixels = IntArray(AMBIENT_GRID_SIZE * AMBIENT_GRID_SIZE)
        try {
            scaled.getPixels(pixels, 0, AMBIENT_GRID_SIZE, 0, 0, AMBIENT_GRID_SIZE, AMBIENT_GRID_SIZE)
        } finally {
            scaled.recycle()
        }

        val allCols = 0 until AMBIENT_GRID_SIZE
        val allRows = 0 until AMBIENT_GRID_SIZE
        val leftRgb = averageRegionRgb(pixels, 0 until AMBIENT_EDGE_SPAN, allRows)
        val rightRgb = averageRegionRgb(
            pixels,
            (AMBIENT_GRID_SIZE - AMBIENT_EDGE_SPAN) until AMBIENT_GRID_SIZE,
            allRows,
        )
        val topRgb = averageRegionRgb(pixels, allCols, 0 until AMBIENT_EDGE_SPAN)
        val bottomRgb = averageRegionRgb(
            pixels,
            allCols,
            (AMBIENT_GRID_SIZE - AMBIENT_EDGE_SPAN) until AMBIENT_GRID_SIZE,
        )

        PortraitAmbientPalette(
            leftOuter = toAmbientColor(
                leftRgb,
                AMBIENT_OUTER_VALUE_SCALE,
                AMBIENT_OUTER_VALUE_MIN,
                AMBIENT_OUTER_VALUE_MAX,
            ),
            leftInner = toAmbientColor(
                leftRgb,
                AMBIENT_INNER_VALUE_SCALE,
                AMBIENT_INNER_VALUE_MIN,
                AMBIENT_INNER_VALUE_MAX,
            ),
            rightInner = toAmbientColor(
                rightRgb,
                AMBIENT_INNER_VALUE_SCALE,
                AMBIENT_INNER_VALUE_MIN,
                AMBIENT_INNER_VALUE_MAX,
            ),
            rightOuter = toAmbientColor(
                rightRgb,
                AMBIENT_OUTER_VALUE_SCALE,
                AMBIENT_OUTER_VALUE_MIN,
                AMBIENT_OUTER_VALUE_MAX,
            ),
            topTint = toAmbientColor(
                topRgb,
                AMBIENT_INNER_VALUE_SCALE,
                AMBIENT_INNER_VALUE_MIN,
                AMBIENT_INNER_VALUE_MAX,
                alpha = AMBIENT_VERTICAL_TINT_ALPHA,
            ),
            bottomTint = toAmbientColor(
                bottomRgb,
                AMBIENT_INNER_VALUE_SCALE,
                AMBIENT_INNER_VALUE_MIN,
                AMBIENT_INNER_VALUE_MAX,
                alpha = AMBIENT_VERTICAL_TINT_ALPHA,
            ),
        )
    }.getOrNull()
}

private fun Modifier.portraitAmbientBackdrop(
    palette: PortraitAmbientPalette?,
    fallbackColor: Color,
): Modifier = drawBehind {
    if (palette == null) {
        drawRect(fallbackColor)
        return@drawBehind
    }
    drawRect(
        brush = Brush.horizontalGradient(
            colorStops = arrayOf(
                0.00f to palette.leftOuter,
                AMBIENT_STOP_LEFT_INNER to palette.leftInner,
                AMBIENT_STOP_RIGHT_INNER to palette.rightInner,
                1.00f to palette.rightOuter,
            ),
        ),
    )
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(palette.topTint, Color.Transparent, palette.bottomTint),
        ),
    )
}

/**
 * Renders an already-decoded [Bitmap] thumbnail with the same portrait ambient glow backdrop
 * used by [PortraitAwareThumbnailImage], enabling zero-flash frame-0 hits from memory cache.
 */
@Composable
fun PortraitAwareBitmapImage(
    rawBitmap: Bitmap,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    blurPortraitBackdrop: Boolean = true,
) {
    val cachedImageBitmap = remember(rawBitmap) { rawBitmap.asImageBitmap() }
    val isPortrait = blurPortraitBackdrop &&
        contentScale == ContentScale.Crop &&
        isPortraitSize(rawBitmap.width, rawBitmap.height)
    if (isPortrait) {
        val ambientPalette = remember(rawBitmap) { extractAmbientPalette(rawBitmap) }
        Box(
            modifier = modifier
                .clipToBounds()
                .portraitAmbientBackdrop(ambientPalette, GyroColors.SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = cachedImageBitmap,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        Image(
            bitmap = cachedImageBitmap,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    }
}

/**
 * Renders an [AsyncImagePainter] thumbnail, preserving original aspect ratio with an ambient
 * color-glow backdrop whenever the loaded image is portrait and [contentScale] is [ContentScale.Crop].
 */
@Composable
fun PortraitAwareThumbnailImage(
    painter: AsyncImagePainter,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    blurPortraitBackdrop: Boolean = true,
) {
    val painterState by painter.state.collectAsState()
    val rawBitmap = (painterState as? AsyncImagePainter.State.Success)
        ?.result
        ?.image
        ?.let { (it as? BitmapImage)?.bitmap }
    val isPortrait = blurPortraitBackdrop &&
        contentScale == ContentScale.Crop &&
        rawBitmap != null &&
        isPortraitSize(rawBitmap.width, rawBitmap.height)
    if (isPortrait) {
        val ambientPalette = remember(rawBitmap) { extractAmbientPalette(rawBitmap) }
        Box(
            modifier = modifier
                .clipToBounds()
                .portraitAmbientBackdrop(ambientPalette, GyroColors.SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painter,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        Image(
            painter = painter,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    }
}

/**
 * High-performance video thumbnail component powered by Coil 3.
 *
 * Uses the [ImageLoader] installed in [VideoThumbnailLoaderHost] to prioritize hardware-accelerated
 * system thumbnails and throttled fallback frame extraction without coupling `:core:ui` to
 * `:core:data`.
 */
@Composable
fun VideoThumbnail(
    uri: Uri,
    modifier: Modifier = Modifier,
    targetWidth: Int = VideoThumbnailDefaults.DEFAULT_WIDTH,
    targetHeight: Int = VideoThumbnailDefaults.DEFAULT_HEIGHT,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
    crossfade: Boolean = true,
    showPlaceholder: Boolean = true,
    blurPortraitBackdrop: Boolean = true,
    placeholder: @Composable (() -> Unit)? = null,
) {
    val context = LocalContext.current

    val imageLoader = remember(context) { VideoThumbnailLoaderHost.get(context) }
    val cacheKeyStr = remember(uri, targetWidth, targetHeight) {
        "video_thumb:$uri:${targetWidth}x$targetHeight"
    }
    val cachedRawBitmap: Bitmap? = remember(imageLoader, cacheKeyStr) {
        val cache = imageLoader.memoryCache ?: return@remember null
        val entry = cache[MemoryCache.Key(cacheKeyStr)]
            ?: cache.keys.firstOrNull { it.key == cacheKeyStr }?.let { cache[it] }
        (entry?.image as? BitmapImage)?.bitmap
    }
    if (cachedRawBitmap != null) {
        PortraitAwareBitmapImage(
            rawBitmap = cachedRawBitmap,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
            blurPortraitBackdrop = blurPortraitBackdrop,
        )
        return
    }

    val request = remember(uri, context, targetWidth, targetHeight, crossfade, cacheKeyStr) {
        ImageRequest.Builder(context)
            .data(uri)
            .size(targetWidth, targetHeight)
            .memoryCacheKey(cacheKeyStr)
            .placeholderMemoryCacheKey(cacheKeyStr)
            .crossfade(crossfade)
            .videoFramePercent(VIDEO_FRAME_PERCENT)
            .build()
    }

    Box(
        modifier = if (showPlaceholder) modifier.background(GyroColors.SurfaceVariant) else modifier,
        contentAlignment = Alignment.Center
    ) {
        // Keep static placeholder behind AsyncImage so opaque cropped video frames cover it in the
        // draw phase without triggering per-thumbnail recomposition on load completion.
        if (showPlaceholder) {
            if (placeholder != null) {
                placeholder()
            } else {
                Icon(
                    imageVector = GyroIcons.Play,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        val painter = rememberAsyncImagePainter(
            model = request,
            imageLoader = imageLoader,
        )
        PortraitAwareThumbnailImage(
            painter = painter,
            contentDescription = contentDescription,
            contentScale = contentScale,
            blurPortraitBackdrop = blurPortraitBackdrop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
