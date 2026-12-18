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

/**
 * 经过弹道排版预计算后的弹幕实例。
 */
internal data class PositionedDanmaku(
    val item: DanmakuItem,
    val trackIndex: Int,
    val textWidth: Float,
)

/**
 * 判定滚动弹道对于候选弹幕 [newItem] 是否安全（入场不重叠、屏幕内不追尾）。
 */
internal fun isScrollTrackSafe(
    lastItem: DanmakuItem,
    lastWidth: Float,
    newItem: DanmakuItem,
    newWidth: Float,
    canvasWidth: Float,
    durationMs: Long,
    minSpacingPx: Float = DEFAULT_MIN_SPACING_PX,
): Boolean {
    val deltaT = newItem.timeMs - lastItem.timeMs
    if (deltaT < 0L) return false
    if (deltaT >= durationMs) return true

    val tailX = (canvasWidth + lastWidth) * (1f - deltaT.toFloat() / durationMs)
    if (tailX > canvasWidth - minSpacingPx) {
        return false
    }
    if (newWidth <= lastWidth) {
        return true
    }

    val elapsedNew = durationMs - deltaT
    val headX = canvasWidth - (elapsedNew.toFloat() / durationMs) * (canvasWidth + newWidth)
    return headX >= minSpacingPx
}

/**
 * 基于空间防重叠与时间防追尾动态弹道分配算法，为整组弹幕预计算弹道与排版。
 */
internal fun computeDanmakuLayout(
    danmakus: List<DanmakuItem>,
    canvasWidth: Float,
    canvasHeight: Float,
    trackHeightPx: Float,
    durationMs: Long = DanmakuDisplaySettings.BASE_SCROLL_DURATION_MS,
    measureTextWidth: (String) -> Float,
    minSpacingPx: Float = DEFAULT_MIN_SPACING_PX,
    displayAreaRatio: Float = DanmakuDisplaySettings.DEFAULT_DISPLAY_AREA_RATIO,
    fixedDurationMs: Long = FIXED_DURATION_MS,
): List<PositionedDanmaku> {
    if (danmakus.isEmpty() || canvasWidth <= 0f || canvasHeight <= 0f || trackHeightPx <= 0f) {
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

    val lastScrollItems = arrayOfNulls<DanmakuItem>(maxScrollTracks)
    val lastScrollWidths = FloatArray(maxScrollTracks)
    val topTracksFreeUntil = LongArray(maxTopTracks) { 0L }
    val bottomTracksFreeUntil = LongArray(maxBottomTracks) { 0L }

    val result = ArrayList<PositionedDanmaku>(danmakus.size)
    for (item in danmakus) {
        val textWidth = measureTextWidth(item.text)
        val track = when (item.mode) {
            DanmakuMode.SCROLL -> assignScrollTrack(
                item = item,
                textWidth = textWidth,
                lastItems = lastScrollItems,
                lastWidths = lastScrollWidths,
                canvasWidth = canvasWidth,
                durationMs = durationMs,
                minSpacingPx = minSpacingPx,
            )
            DanmakuMode.TOP -> assignFixedTrack(item.timeMs, topTracksFreeUntil, fixedDurationMs)
            DanmakuMode.BOTTOM -> assignFixedTrack(item.timeMs, bottomTracksFreeUntil, fixedDurationMs)
        }
        result.add(PositionedDanmaku(item, track, textWidth))
    }
    return result
}

private fun assignScrollTrack(
    item: DanmakuItem,
    textWidth: Float,
    lastItems: Array<DanmakuItem?>,
    lastWidths: FloatArray,
    canvasWidth: Float,
    durationMs: Long,
    minSpacingPx: Float,
): Int {
    for (track in lastItems.indices) {
        val lastItem = lastItems[track]
        if (lastItem == null || isScrollTrackSafe(
                lastItem = lastItem,
                lastWidth = lastWidths[track],
                newItem = item,
                newWidth = textWidth,
                canvasWidth = canvasWidth,
                durationMs = durationMs,
                minSpacingPx = minSpacingPx,
            )
        ) {
            lastItems[track] = item
            lastWidths[track] = textWidth
            return track
        }
    }
    var minTailX = Float.MAX_VALUE
    var bestTrack = 0
    for (track in lastItems.indices) {
        val lastItem = lastItems[track]!!
        val elapsed = (item.timeMs - lastItem.timeMs).coerceAtLeast(0L)
        val tailX = (canvasWidth + lastWidths[track]) * (1f - elapsed.toFloat() / durationMs)
        if (tailX < minTailX) {
            minTailX = tailX
            bestTrack = track
        }
    }
    lastItems[bestTrack] = item
    lastWidths[bestTrack] = textWidth
    return bestTrack
}

private fun assignFixedTrack(
    timeMs: Long,
    tracksFreeUntil: LongArray,
    fixedDurationMs: Long,
): Int {
    val chosen = (tracksFreeUntil.indices.firstOrNull { tracksFreeUntil[it] <= timeMs })
        ?: (tracksFreeUntil.indices.minByOrNull { tracksFreeUntil[it] } ?: 0)
    tracksFreeUntil[chosen] = timeMs + fixedDurationMs
    return chosen
}

/**
 * 二分查找当前活跃时间窗口的已排版弹幕。
 */
internal fun findActivePositionedDanmakus(
    danmakus: List<PositionedDanmaku>,
    currentMs: Long,
    scrollDurationMs: Long = DanmakuDisplaySettings.BASE_SCROLL_DURATION_MS,
): List<PositionedDanmaku> {
    if (danmakus.isEmpty() || currentMs < 0L) return emptyList()
    val maxWindow = maxOf(scrollDurationMs, FIXED_DURATION_MS)
    val minTime = currentMs - maxWindow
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
        val isActive = when (posItem.item.mode) {
            DanmakuMode.SCROLL -> elapsed in 0L..scrollDurationMs
            DanmakuMode.TOP, DanmakuMode.BOTTOM -> elapsed in 0L..FIXED_DURATION_MS
        }
        if (isActive) {
            result.add(posItem)
        }
    }
    return result
}

/**
 * 高性能 Compose Canvas 弹幕渲染层。
 */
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
    val scrollDurationMs = (DanmakuDisplaySettings.BASE_SCROLL_DURATION_MS / speedMultiplier)
        .toLong()
        .coerceIn(3_000L, 18_000L)
    val areaRatio = displaySettings.displayAreaRatio.coerceIn(0.25f, 1.0f)

    val density = LocalDensity.current
    val fontSizePx = with(density) { fontSizeSp.sp.toPx() }
    val trackHeightPx = with(density) { (fontSizeSp * 1.65f).dp.toPx() }
    val strokeWidthPx = with(density) { 1.25.dp.toPx() }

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

    val renderedPositionMs = animPosition.value.toLong()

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
            scrollDurationMs,
            areaRatio,
        ) {
            if (canvasWidthPx > 0f && canvasHeightPx > 0f) {
                computeDanmakuLayout(
                    danmakus = sortedDanmakus,
                    canvasWidth = canvasWidthPx,
                    canvasHeight = canvasHeightPx,
                    trackHeightPx = trackHeightPx,
                    durationMs = scrollDurationMs,
                    measureTextWidth = { fillPaint.measureText(it) },
                    displayAreaRatio = areaRatio,
                )
            } else {
                emptyList()
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            runCatching {
                val canvasWidth = size.width
                val canvasHeight = size.height
                if (canvasWidth <= 0f || canvasHeight <= 0f) return@runCatching

                val nativeCanvas = drawContext.canvas.nativeCanvas
                val visibleItems = findActivePositionedDanmakus(
                    danmakus = positionedDanmakus,
                    currentMs = renderedPositionMs,
                    scrollDurationMs = scrollDurationMs,
                )
                val bottomBaseY = if (areaRatio > 0.85f) {
                    canvasHeight * 0.88f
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
                            val progress = elapsed.toFloat() / scrollDurationMs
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
