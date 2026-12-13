package dev.gyro.feature.player.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import dev.gyro.feature.player.component.common.RangeEndpoint
import kotlin.math.abs
import kotlin.math.roundToLong

/** 画廊时间轴上的一段可编辑区间；[id] 让端点拖动回调能指回具体的区段。 */
internal data class GalleryTimelineRange(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val color: Color,
    /** 尚未落库的建议区间：画得淡一些，拖任一端即变成真实区间。 */
    val placeholder: Boolean = false,
    /** 非当前焦点的上下文区间只读展示，不挂手柄。 */
    val editable: Boolean = true,
)

/** 画廊时间轴上的单点标记（如仅设置了 A 或仅设置了 B）。 */
internal data class GalleryTimelineMarker(
    val timeMs: Long,
    val color: Color,
)

/**
 * 逐帧画廊的时间轴：全片比例的一条轨道，叠加可拖端点的手柄。
 *
 * 与底部栏的 [PlayerScrubBar] 分开实现，避免把手柄拖动塞进那套「上滑进画廊 / 下拉关闭」
 * 的方向锁手势里。这里的纵向手势不消费，交给面板本身的向下拖动关闭。
 */
@Composable
internal fun GalleryRangeTimeline(
    durationMs: Long,
    playheadMs: Long,
    bufferedMs: Long,
    ranges: List<GalleryTimelineRange>,
    scrubState: PlayerScrubState,
    onSeekFraction: (Float) -> Unit,
    onEndpointDrag: (id: String, endpoint: RangeEndpoint, positionMs: Long, committed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    markers: List<GalleryTimelineMarker> = emptyList(),
    chapters: List<ChapterInfo> = emptyList(),
    enabled: Boolean = true,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val playheadFraction = (playheadMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / safeDuration).coerceIn(0f, 1f)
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

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(TimelineHeight),
    ) {
        val edgePad: Dp = TimelineHandleSize / 2
        val usableWidth: Dp = (maxWidth - edgePad * 2).coerceAtLeast(1.dp)

        Canvas(modifier = Modifier.fillMaxSize()) {
            val padPx = edgePad.toPx()
            val usablePx = (size.width - padPx * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val trackHeight = 4.dp.toPx()

            fun xOf(fraction: Float): Float = padPx + fraction * usablePx

            drawLine(
                color = Color.White.copy(alpha = 0.18f),
                start = Offset(padPx, centerY),
                end = Offset(padPx + usablePx, centerY),
                strokeWidth = trackHeight,
                cap = StrokeCap.Round,
            )
            if (bufferedFraction > 0f) {
                drawLine(
                    color = Color.White.copy(alpha = 0.30f),
                    start = Offset(padPx, centerY),
                    end = Offset(xOf(bufferedFraction), centerY),
                    strokeWidth = trackHeight,
                    cap = StrokeCap.Round,
                )
            }
            ranges.forEach { range ->
                val startFraction = (range.startMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                val endFraction = (range.endMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                val left = xOf(startFraction)
                val right = xOf(endFraction)
                val alpha = when {
                    !range.editable -> 0.28f
                    range.placeholder -> 0.32f
                    else -> 0.85f
                }
                drawRoundRect(
                    color = range.color.copy(alpha = alpha),
                    topLeft = Offset(left, centerY - trackHeight / 2f),
                    size = Size((right - left).coerceAtLeast(trackHeight), trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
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
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(
                color = Color.White,
                radius = 5.dp.toPx(),
                center = Offset(xOf(playheadFraction), centerY),
            )
        }

        // 未点中手柄时：拖动只更新本地 scrub 进度（时间码与播放头跟手），抬手才真跳一次，
        // 避免拖动过程中不停 seek 导致反复缓冲、转圈闪动。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(enabled, safeDuration) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val padPx = TimelineHandleSize.toPx() / 2f
                        val usablePx = (size.width - padPx * 2f).coerceAtLeast(1f)
                        fun fractionAt(x: Float): Float =
                            ((x - padPx) / usablePx).coerceIn(0f, 1f)

                        var scrubbing = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.pressed) {
                                if (!scrubbing && abs(change.position.x - down.position.x) >= touchSlopPx) {
                                    scrubbing = true
                                    change.consume()
                                    scrubState.begin(fractionAt(change.position.x))
                                }
                                if (scrubbing) {
                                    change.consume()
                                    scrubState.update(fractionAt(change.position.x))
                                }
                            } else {
                                change.consume()
                                if (scrubbing) {
                                    val fraction = scrubState.fraction
                                    scrubState.end(fraction)
                                    latestSeek(fraction)
                                } else {
                                    val fraction = fractionAt(down.position.x)
                                    scrubState.begin(fraction)
                                    scrubState.end(fraction)
                                    latestSeek(fraction)
                                }
                                break
                            }
                        }
                    }
                },
        )

        ranges.forEach { range ->
            if (!range.editable) return@forEach
            TimelineEndpointHandle(
                range = range,
                endpoint = RangeEndpoint.START,
                safeDuration = safeDuration,
                usableWidth = usableWidth,
                edgePad = edgePad,
                enabled = enabled,
                onEndpointDrag = onEndpointDrag,
            )
            TimelineEndpointHandle(
                range = range,
                endpoint = RangeEndpoint.END,
                safeDuration = safeDuration,
                usableWidth = usableWidth,
                edgePad = edgePad,
                enabled = enabled,
                onEndpointDrag = onEndpointDrag,
            )
        }
    }
}

@Composable
private fun TimelineEndpointHandle(
    range: GalleryTimelineRange,
    endpoint: RangeEndpoint,
    safeDuration: Long,
    usableWidth: Dp,
    edgePad: Dp,
    enabled: Boolean,
    onEndpointDrag: (id: String, endpoint: RangeEndpoint, positionMs: Long, committed: Boolean) -> Unit,
) {
    val valueMs = if (endpoint == RangeEndpoint.START) range.startMs else range.endMs
    val fraction = (valueMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val left = (edgePad + usableWidth * fraction - TimelineHandleSize / 2)
        .coerceIn(0.dp, edgePad + usableWidth - TimelineHandleSize / 2)
    var dragMs by remember(range.id, endpoint) { mutableStateOf<Long?>(null) }
    val latestDrag by rememberUpdatedState(onEndpointDrag)

    Box(
        modifier = Modifier
            .offset(x = left, y = (TimelineHeight - TimelineHandleSize) / 2)
            .size(TimelineHandleSize)
            .pointerInput(range.id, endpoint, safeDuration, usableWidth, enabled) {
                if (!enabled) return@pointerInput
                val msPerPx = safeDuration.toFloat() / usableWidth.toPx()
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragMs = if (endpoint == RangeEndpoint.START) range.startMs else range.endMs
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val next = ((dragMs ?: valueMs) + (dragAmount * msPerPx).roundToLong())
                            .coerceIn(0L, safeDuration)
                        dragMs = next
                        latestDrag(range.id, endpoint, next, false)
                    },
                    onDragEnd = {
                        dragMs?.let { latestDrag(range.id, endpoint, it, true) }
                        dragMs = null
                    },
                    onDragCancel = {
                        dragMs?.let { latestDrag(range.id, endpoint, it, true) }
                        dragMs = null
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(TimelineHandleSize)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val strokeColor = if (range.placeholder) range.color.copy(alpha = 0.55f) else range.color
            drawCircle(color = Color.Black.copy(alpha = 0.85f), radius = 7.dp.toPx(), center = center)
            drawCircle(
                color = strokeColor,
                radius = 7.dp.toPx(),
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx()),
            )
        }
    }
}

private val TimelineHeight: Dp = 36.dp
private val TimelineHandleSize: Dp = 28.dp
