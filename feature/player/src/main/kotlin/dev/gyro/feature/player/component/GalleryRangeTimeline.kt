package dev.gyro.feature.player.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.model.ChapterInfo
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.gesture.DragAxis
import dev.gyro.feature.player.gesture.HORIZONTAL_SEEK_DOMINANCE
import kotlin.math.abs

/** 画廊时间轴上的区间高亮；[highlighted] 区分当前正在编辑的主区间与只读上下文区间。 */
internal data class GalleryTimelineRange(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val color: Color,
    val highlighted: Boolean = true,
)

/** 画廊时间轴上的单点标记（如仅设置了 A 或仅设置了 B）。 */
internal data class GalleryTimelineMarker(
    val timeMs: Long,
    val color: Color,
)

/**
 * 逐帧画廊的时间轴：全片比例的一条轨道，用于粗调定位与总览区间。
 *
 * 高频播放头与缓冲进度仅在 `Canvas` 绘制阶段通过 lambda 读取，避免每帧触发重组。
 */
@Composable
internal fun GalleryRangeTimeline(
    durationMs: Long,
    playheadMsProvider: () -> Long,
    bufferedMsProvider: () -> Long,
    ranges: List<GalleryTimelineRange>,
    scrubState: PlayerScrubState,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    markers: List<GalleryTimelineMarker> = emptyList(),
    chapters: List<ChapterInfo> = emptyList(),
    enabled: Boolean = true,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val chapterFractions = remember(chapters, durationMs) {
        if (durationMs <= 0L) {
            emptyList()
        } else {
            chapters.mapNotNull { chapter ->
                if (chapter.timeMs > 0L && chapter.timeMs < durationMs) {
                    (chapter.timeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
            }
        }
    }
    val latestSeek by rememberUpdatedState(onSeekFraction)
    val touchSlopPx = LocalViewConfiguration.current.touchSlop

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(TimelineHeight),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padPx = PlayheadRadius.toPx()
            val usablePx = (size.width - padPx * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val trackHeight = 4.dp.toPx()
            val playheadFraction = (playheadMsProvider().toFloat() / safeDuration).coerceIn(0f, 1f)
            val bufferedFraction = (bufferedMsProvider().toFloat() / safeDuration).coerceIn(0f, 1f)

            fun xOf(fraction: Float): Float = padPx + fraction * usablePx

            val trackTop = centerY - trackHeight / 2f
            val trackRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(padPx, trackTop),
                size = Size(usablePx, trackHeight),
                cornerRadius = trackRadius,
            )
            if (bufferedFraction > 0f) {
                val bufferedWidth = (bufferedFraction * usablePx)
                    .coerceAtLeast(trackHeight)
                    .coerceAtMost(usablePx)
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.36f),
                    topLeft = Offset(padPx, trackTop),
                    size = Size(bufferedWidth, trackHeight),
                    cornerRadius = trackRadius,
                )
            }
            ranges.forEach { range ->
                val startFraction = (range.startMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                val endFraction = (range.endMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                val left = xOf(startFraction)
                val right = xOf(endFraction)
                val rangeWidth = (right - left).coerceAtLeast(trackHeight).coerceAtMost(usablePx)
                val clampedLeft = left.coerceAtMost(padPx + usablePx - rangeWidth).coerceAtLeast(padPx)
                drawRoundRect(
                    color = range.color.copy(alpha = if (range.highlighted) 0.90f else 0.55f),
                    topLeft = Offset(clampedLeft, trackTop),
                    size = Size(rangeWidth, trackHeight),
                    cornerRadius = trackRadius,
                )
            }
            chapterFractions.forEach { fraction ->
                val x = xOf(fraction)
                drawLine(
                    color = Color.White.copy(alpha = 0.55f),
                    start = Offset(x, centerY - 6.dp.toPx()),
                    end = Offset(x, centerY + 6.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            markers.forEach { marker ->
                val markerFraction = (marker.timeMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                val x = xOf(markerFraction)
                drawLine(
                    color = marker.color,
                    start = Offset(x, centerY - 7.dp.toPx()),
                    end = Offset(x, centerY + 7.dp.toPx()),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(
                color = Color.White,
                radius = PlayheadRadius.toPx(),
                center = Offset(xOf(playheadFraction), centerY),
            )
        }

        // 拖动只更新本地 scrub 进度（时间码与胶卷跟手），抬手才真 seek 一次，
        // 避免拖动过程中不停 seek 导致反复缓冲、转圈闪动。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(enabled, safeDuration) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val padPx = PlayheadRadius.toPx()
                        val usablePx = (size.width - padPx * 2f).coerceAtLeast(1f)
                        fun fractionAt(x: Float): Float =
                            ((x - padPx) / usablePx).coerceIn(0f, 1f)

                        var axis: DragAxis? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.pressed) {
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (axis == null) {
                                    if (change.isConsumed) break
                                    if (abs(dy) >= touchSlopPx && abs(dy) > abs(dx)) {
                                        axis = DragAxis.VERTICAL
                                        break
                                    } else if (abs(dx) >= touchSlopPx && abs(dx) > abs(dy) * HORIZONTAL_SEEK_DOMINANCE) {
                                        axis = DragAxis.HORIZONTAL
                                        change.consume()
                                        scrubState.begin(fractionAt(change.position.x))
                                    }
                                }
                                if (axis == DragAxis.HORIZONTAL) {
                                    change.consume()
                                    scrubState.update(fractionAt(change.position.x))
                                }
                            } else {
                                if (axis == DragAxis.HORIZONTAL) {
                                    change.consume()
                                    val fraction = scrubState.fraction
                                    scrubState.end(fraction)
                                    latestSeek(fraction)
                                } else if (axis == null && !change.isConsumed) {
                                    val dx = abs(change.position.x - down.position.x)
                                    val dy = abs(change.position.y - down.position.y)
                                    if (dx < touchSlopPx && dy < touchSlopPx) {
                                        change.consume()
                                        val fraction = fractionAt(down.position.x)
                                        scrubState.begin(fraction)
                                        scrubState.end(fraction)
                                        latestSeek(fraction)
                                    }
                                }
                                break
                            }
                        }
                    }
                },
        )
    }
}

private val TimelineHeight: Dp = 26.dp
private val PlayheadRadius: Dp = 5.dp
