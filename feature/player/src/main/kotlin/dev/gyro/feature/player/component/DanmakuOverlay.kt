package dev.gyro.feature.player.component

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DanmakuItem
import dev.gyro.core.model.DanmakuMode
import kotlin.math.abs

private const val FIXED_DURATION_MS = 4_000L
private const val DEFAULT_MIN_SPACING_PX = 32f
private const val INTERPOLATION_WINDOW_MS = 500L
private const val MAX_VISIBLE_DANMAKU = 80
private const val MIN_SCROLL_DURATION_MS = 3_000L
private const val MAX_SCROLL_DURATION_MS = 24_000L

/** Danmaku instance after trajectory layout precomputation. */
internal data class PositionedDanmaku(
    val item: DanmakuItem,
    val trackIndex: Int,
    val textWidth: Float,
    val durationMs: Long,
)

/** Under the constant pixel-speed model, decides whether a scrolling track is safe for a candidate danmaku (the previous tail has fully left the right edge with spacing). */
internal fun isScrollTrackSafe(
    lastTimeMs: Long,
    lastWidth: Float,
    newTimeMs: Long,
    speedPxPerSec: Float,
    minSpacingPx: Float = DEFAULT_MIN_SPACING_PX,
): Boolean {
    if (newTimeMs < lastTimeMs || speedPxPerSec <= 0f) return false
    val clearTimeMs = lastTimeMs + (((lastWidth + minSpacingPx) / speedPxPerSec) * 1000f).toLong()
    return newTimeMs >= clearTimeMs
}

/**
 * Precomputes track, duration and layout for a whole batch of danmaku using constant pixel speed and anti-overlap track allocation.
 * Overflow danmaku are skipped when all tracks are full, avoiding a smeared mess during intense scenes.
 */
internal fun computeDanmakuLayout(
    danmakus: List<DanmakuItem>,
    canvasWidth: Float,
    canvasHeight: Float,
    trackHeightPx: Float,
    speedPxPerSec: Float,
    measureTextWidth: (String) -> Float,
    minSpacingPx: Float = DEFAULT_MIN_SPACING_PX,
    displayAreaRatio: Float = DanmakuDisplaySettings.DEFAULT_DISPLAY_AREA_RATIO,
    fixedDurationMs: Long = FIXED_DURATION_MS,
): List<PositionedDanmaku> {
    val hasInvalidDimensions = canvasWidth <= 0f || canvasHeight <= 0f || trackHeightPx <= 0f || speedPxPerSec <= 0f
    if (danmakus.isEmpty() || hasInvalidDimensions) {
        return emptyList()
    }

    val effectiveRatio = displayAreaRatio.coerceIn(0.25f, 1.0f)
    val availableHeight = if (effectiveRatio > 0.85f) {
        canvasHeight * 0.96f
    } else {
        canvasHeight * effectiveRatio
    }
    val maxScrollTracks = (availableHeight / trackHeightPx).toInt().coerceAtLeast(1)
    val maxTopTracks = (maxScrollTracks / 2).coerceIn(1, 5)
    val maxBottomTracks = (maxScrollTracks / 2).coerceIn(1, 5)

    val scrollTracksFreeUntil = LongArray(maxScrollTracks)
    val topTracksFreeUntil = LongArray(maxTopTracks)
    val bottomTracksFreeUntil = LongArray(maxBottomTracks)

    val result = ArrayList<PositionedDanmaku>(danmakus.size)
    for (item in danmakus) {
        val textWidth = measureTextWidth(item.text)
        when (item.mode) {
            DanmakuMode.SCROLL -> {
                val track = scrollTracksFreeUntil.indices.firstOrNull { scrollTracksFreeUntil[it] <= item.timeMs }
                    ?: continue
                val itemDurationMs = (((canvasWidth + textWidth) / speedPxPerSec) * 1000f)
                    .toLong()
                    .coerceIn(MIN_SCROLL_DURATION_MS, MAX_SCROLL_DURATION_MS)
                val clearMs = (((textWidth + minSpacingPx) / speedPxPerSec) * 1000f).toLong()
                scrollTracksFreeUntil[track] = item.timeMs + clearMs
                result.add(PositionedDanmaku(item, track, textWidth, itemDurationMs))
            }
            DanmakuMode.TOP -> {
                val track = topTracksFreeUntil.indices.firstOrNull { topTracksFreeUntil[it] <= item.timeMs }
                    ?: continue
                topTracksFreeUntil[track] = item.timeMs + fixedDurationMs
                result.add(PositionedDanmaku(item, track, textWidth, fixedDurationMs))
            }
            DanmakuMode.BOTTOM -> {
                val track = bottomTracksFreeUntil.indices.firstOrNull { bottomTracksFreeUntil[it] <= item.timeMs }
                    ?: continue
                bottomTracksFreeUntil[track] = item.timeMs + fixedDurationMs
                result.add(PositionedDanmaku(item, track, textWidth, fixedDurationMs))
            }
        }
    }
    return result
}

/** Binary-searches laid-out danmaku in the current active time window and caps the number drawn per frame. */
internal fun findActivePositionedDanmakus(
    danmakus: List<PositionedDanmaku>,
    currentMs: Long,
    maxDurationMs: Long = MAX_SCROLL_DURATION_MS,
    maxVisible: Int = MAX_VISIBLE_DANMAKU,
): List<PositionedDanmaku> {
    if (danmakus.isEmpty() || currentMs < 0L || maxVisible <= 0) return emptyList()
    val minTime = currentMs - maxDurationMs.coerceAtLeast(FIXED_DURATION_MS)
    var low = 0
    var high = danmakus.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (danmakus[mid].item.timeMs < minTime) {
            low = mid + 1
        } else {
            high = mid
        }
    }
    val startIndex = low
    if (startIndex >= danmakus.size) return emptyList()

    val result = ArrayList<PositionedDanmaku>(24)
    for (i in startIndex until danmakus.size) {
        val posItem = danmakus[i]
        if (posItem.item.timeMs > currentMs) break
        val elapsed = currentMs - posItem.item.timeMs
        if (elapsed in 0L..posItem.durationMs) {
            result.add(posItem)
            if (result.size >= maxVisible) break
        }
    }
    return result
}

/** High-performance Compose Canvas danmaku render layer. */
@Composable
fun DanmakuOverlay(
    danmakus: List<DanmakuItem>,
    currentPositionMs: Long,
    isEnabled: Boolean,
    isPlaying: Boolean,
    playbackSpeed: Float,
    timeOffsetMs: Long,
    displaySettings: DanmakuDisplaySettings,
    modifier: Modifier = Modifier,
) {
    if (!isEnabled || danmakus.isEmpty() || currentPositionMs < 0L) return

    val filteredDanmakus = remember(
        danmakus,
        displaySettings.showScroll,
        displaySettings.showTop,
        displaySettings.showBottom,
    ) {
        if (displaySettings.showScroll && displaySettings.showTop && displaySettings.showBottom) {
            danmakus
        } else {
            danmakus.filter { item ->
                when (item.mode) {
                    DanmakuMode.SCROLL -> displaySettings.showScroll
                    DanmakuMode.TOP -> displaySettings.showTop
                    DanmakuMode.BOTTOM -> displaySettings.showBottom
                }
            }
        }
    }
    if (filteredDanmakus.isEmpty()) return

    val sortedDanmakus = remember(filteredDanmakus) {
        var sorted = true
        for (i in 0 until filteredDanmakus.size - 1) {
            if (filteredDanmakus[i].timeMs > filteredDanmakus[i + 1].timeMs) {
                sorted = false
                break
            }
        }
        if (sorted) filteredDanmakus else filteredDanmakus.sortedBy { it.timeMs }
    }

    val effectivePositionMs = (currentPositionMs + timeOffsetMs).coerceAtLeast(0L)
    val effectiveAlpha = displaySettings.alpha.coerceIn(0.15f, 1.0f)
    val fontSizeSp = displaySettings.fontSizeSp.coerceIn(12f, 28f)
    val speedMultiplier = displaySettings.speedMultiplier.coerceIn(0.5f, 2.0f)
    val areaRatio = displaySettings.displayAreaRatio.coerceIn(0.25f, 1.0f)

    val density = LocalDensity.current
    val fontSizePx = with(density) { fontSizeSp.sp.toPx() }
    val trackHeightPx = with(density) { (fontSizeSp * 1.65f).dp.toPx() }
    val strokeWidthPx = with(density) { 1.25.dp.toPx() }
    val speedPxPerSec = with(density) { DanmakuDisplaySettings.BASE_SCROLL_SPEED_DP_PER_SEC.dp.toPx() } *
        speedMultiplier

    val fillPaint = remember(fontSizePx) {
        Paint().apply {
            isAntiAlias = true
            textSize = fontSizePx
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.FILL
        }
    }
    val strokePaint = remember(fontSizePx, strokeWidthPx, effectiveAlpha) {
        Paint().apply {
            isAntiAlias = true
            textSize = fontSizePx
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = android.graphics.Color.BLACK
            this.alpha = (effectiveAlpha * 255).toInt()
        }
    }

    val animPosition = remember { Animatable(effectivePositionMs.toFloat()) }
    LaunchedEffect(effectivePositionMs, isPlaying, playbackSpeed) {
        if (!isPlaying) {
            animPosition.snapTo(effectivePositionMs.toFloat())
            return@LaunchedEffect
        }
        val jump = abs(effectivePositionMs - animPosition.value)
        if (jump > 1_500f) {
            animPosition.snapTo(effectivePositionMs.toFloat())
        }
        val targetMs = effectivePositionMs + (INTERPOLATION_WINDOW_MS * playbackSpeed)
        animPosition.animateTo(
            targetValue = targetMs,
            animationSpec = tween(durationMillis = INTERPOLATION_WINDOW_MS.toInt(), easing = LinearEasing),
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val canvasWidthPx = if (maxWidth.isSpecified && maxWidth != Dp.Infinity && maxWidth > 0.dp) {
            with(density) { maxWidth.toPx() }
        } else {
            0f
        }
        val canvasHeightPx = if (maxHeight.isSpecified && maxHeight != Dp.Infinity && maxHeight > 0.dp) {
            with(density) { maxHeight.toPx() }
        } else {
            0f
        }

        val positionedDanmakus = remember(
            sortedDanmakus,
            canvasWidthPx,
            canvasHeightPx,
            trackHeightPx,
            speedPxPerSec,
            areaRatio,
        ) {
            if (canvasWidthPx > 0f && canvasHeightPx > 0f) {
                computeDanmakuLayout(
                    danmakus = sortedDanmakus,
                    canvasWidth = canvasWidthPx,
                    canvasHeight = canvasHeightPx,
                    trackHeightPx = trackHeightPx,
                    speedPxPerSec = speedPxPerSec,
                    measureTextWidth = { fillPaint.measureText(it) },
                    displayAreaRatio = areaRatio,
                )
            } else {
                emptyList()
            }
        }
        val maxWindowDurationMs = remember(positionedDanmakus) {
            positionedDanmakus.maxOfOrNull { it.durationMs }?.coerceAtLeast(FIXED_DURATION_MS)
                ?: FIXED_DURATION_MS
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            runCatching {
                val canvasWidth = size.width
                val canvasHeight = size.height
                if (canvasWidth <= 0f || canvasHeight <= 0f) return@runCatching

                val renderedPositionMs = animPosition.value.toLong()
                val nativeCanvas = drawContext.canvas.nativeCanvas
                val visibleItems = findActivePositionedDanmakus(
                    danmakus = positionedDanmakus,
                    currentMs = renderedPositionMs,
                    maxDurationMs = maxWindowDurationMs,
                )
                val bottomBaseY = if (areaRatio > 0.85f) {
                    canvasHeight * 0.80f
                } else {
                    canvasHeight * areaRatio
                }
                val baseAlpha = (effectiveAlpha * 255).toInt()

                for (posItem in visibleItems) {
                    val item = posItem.item
                    val text = item.text
                    val textWidth = posItem.textWidth
                    val trackIndex = posItem.trackIndex
                    val elapsed = renderedPositionMs - item.timeMs

                    val (x, y) = when (item.mode) {
                        DanmakuMode.SCROLL -> {
                            val progress = elapsed.toFloat() / posItem.durationMs.coerceAtLeast(1L)
                            val posX = canvasWidth - progress * (canvasWidth + textWidth)
                            val posY = (trackIndex + 1) * trackHeightPx
                            posX to posY
                        }
                        DanmakuMode.TOP -> {
                            val posX = (canvasWidth - textWidth) / 2f
                            val posY = (trackIndex + 1) * trackHeightPx
                            posX to posY
                        }
                        DanmakuMode.BOTTOM -> {
                            val posX = (canvasWidth - textWidth) / 2f
                            val posY = bottomBaseY - (trackIndex * trackHeightPx)
                            posX to posY
                        }
                    }

                    nativeCanvas.drawText(text, x, y, strokePaint)

                    val rgb = if (item.color != 0) (item.color and 0x00FFFFFF) else 0x00FFFFFF
                    val itemAlpha = ((item.color ushr 24) and 0xFF).let { if (it == 0) 255 else it }
                    val finalAlpha = ((itemAlpha / 255f) * (baseAlpha / 255f) * 255).toInt()
                    fillPaint.color = rgb or (finalAlpha shl 24)
                    nativeCanvas.drawText(text, x, y, fillPaint)
                }
            }
        }
    }
}
