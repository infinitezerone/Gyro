package dev.gyro.feature.player.component

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroPlayerTokens
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.time.formatDuration
import kotlinx.coroutines.delay

private const val UNCACHED_SCROLL_DEBOUNCE_MS = 60L

/**
 * Degraded stand-in for the filmstrip: ticks sit on each slot's left boundary so time matches
 * the center cursor line pixel-for-pixel.
 */
@Composable
internal fun TimeRulerCard(
    timeMs: Long,
    durationMs: Long,
    cardWidth: Dp,
    cardHeight: Dp,
) {
    Box(
        modifier = Modifier.size(width = cardWidth, height = cardHeight)
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(14.dp)
                    .background(Color.White.copy(alpha = 0.50f))
            )
            if (cardWidth >= 34.dp) {
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = formatDuration(timeMs, padHours = durationMs >= 3600_000L),
                    fontSize = 9.sp,
                    color = Color.White.copy(alpha = 0.78f),
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
            }
        }
    }
}

/** Filmstrip thumbnail item card: when the tail is shorter than a full step, the right side is cropped proportionally, avoiding a squeezed last frame. */
@Composable
internal fun FilmstripThumbnailCard(
    timeMs: Long,
    fallbackBitmap: Bitmap?,
    slotWidth: Dp,
    fullImageWidth: Dp,
    cardHeight: Dp = 70.dp,
    peekThumbnail: ((timeMs: Long) -> Bitmap?)? = null,
    loadThumbnail: (suspend (timeMs: Long) -> Bitmap?)?,
    isScrollingProvider: (() -> Boolean)? = null,
) {
    val cachedBitmap = remember(timeMs, peekThumbnail) { peekThumbnail?.invoke(timeMs) }
    val bitmap = if (cachedBitmap != null) {
        cachedBitmap
    } else {
        val loaded by produceState<Bitmap?>(initialValue = fallbackBitmap, key1 = timeMs, key2 = loadThumbnail) {
            if (loadThumbnail != null) {
                if (isScrollingProvider?.invoke() == true) {
                    delay(UNCACHED_SCROLL_DEBOUNCE_MS)
                }
                value = loadThumbnail(timeMs) ?: fallbackBitmap
            }
        }
        loaded
    }

    Box(
        modifier = Modifier
            .size(width = slotWidth, height = cardHeight)
            .clipToBounds()
            .background(Color.Black),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (bitmap != null) {
            val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .requiredWidth(fullImageWidth)
                    .height(cardHeight)
            )
        } else {
            Box(
                modifier = Modifier
                    .requiredWidth(fullImageWidth)
                    .height(cardHeight)
                    .background(Color(0xFF1A1A1D)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = GyroIcons.Movie,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** Leaf-level timecode display: derived from whole seconds, avoiding recomposing the outer panel every frame during 60/120fps playback interpolation or dragging. */
@Composable
internal fun GalleryTimecodeText(
    effectiveTimeMsProvider: () -> Long,
    durationMs: Long,
    padHours: Boolean,
    tokens: GyroPlayerTokens,
    modifier: Modifier = Modifier,
) {
    val currentSecond by remember(effectiveTimeMsProvider) {
        derivedStateOf { (effectiveTimeMsProvider() / 1_000L).coerceAtLeast(0L) }
    }
    val formattedDuration = remember(durationMs, padHours) {
        " / " + formatDuration(durationMs, padHours = padHours)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatDuration(currentSecond * 1_000L, padHours = padHours),
            style = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.ink,
                fontFeatureSettings = "tnum",
                shadow = Shadow(color = Color.Black, blurRadius = 6f),
            ),
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = formattedDuration,
            style = TextStyle(
                fontSize = 13.sp,
                fontWeight = FontWeight.Normal,
                color = tokens.inkSecondary,
                fontFeatureSettings = "tnum",
                shadow = Shadow(color = Color.Black, blurRadius = 6f),
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Leaf-level chapter title and haptic feedback: recomposes itself and fires one light vibration only when crossing a chapter boundary. */
@Composable
internal fun GalleryChapterText(
    chapters: List<ChapterInfo>,
    effectiveTimeMsProvider: () -> Long,
    isScrubbingProvider: () -> Boolean,
    tokens: GyroPlayerTokens,
    modifier: Modifier = Modifier,
) {
    val activeChapter by remember(chapters, effectiveTimeMsProvider) {
        derivedStateOf {
            val timeMs = effectiveTimeMsProvider()
            chapters.lastOrNull { it.timeMs <= timeMs }
        }
    }
    val chapterHaptics = rememberChapterHaptics()
    var lastChapterTimeMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(activeChapter?.timeMs) {
        val nextChapterTime = activeChapter?.timeMs
        if (lastChapterTimeMs != null && nextChapterTime != lastChapterTimeMs && isScrubbingProvider()) {
            chapterHaptics.tick()
        }
        lastChapterTimeMs = nextChapterTime
    }

    val chapter = activeChapter
    if (chapter != null) {
        Text(
            text = chapter.title,
            style = TextStyle(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.inkSecondary,
                shadow = Shadow(color = Color.Black, blurRadius = 4f),
            ),
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    } else {
        Spacer(modifier = modifier)
    }
}
