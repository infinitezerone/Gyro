package dev.gyro.feature.player.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.gyro.feature.player.component.common.RangeEndpoint
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 剪辑软件风格的胶卷包裹框与左右 Handle 精调层。
 *
 * 注意：此层必须使用胶卷真实滚动中心时间 [filmstripCenterTimeMs]，而不是拖动中的预览时间，
 * 这样拖动胶卷上的左右 Handle 时，包裹框边界才会紧跟手指移动而不发生跳变。
 */
@Composable
internal fun GalleryFilmstripTrimOverlay(
    range: GalleryTimelineRange?,
    marker: GalleryTimelineMarker?,
    filmstripCenterTimeMs: Long,
    stepMs: Long,
    slotWidthPx: Float,
    viewportWidthPx: Float,
    durationMs: Long,
    onEndpointDrag: (id: String, endpoint: RangeEndpoint, targetMs: Long, committed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (stepMs <= 0L || slotWidthPx <= 0f || viewportWidthPx <= 0f) return

    val density = LocalDensity.current
    val handleVisualWidthPx = with(density) { HANDLE_VISUAL_WIDTH.toPx() }
    val handleTouchWidthPx = with(density) { HANDLE_TOUCH_WIDTH.toPx() }

    Box(modifier = modifier.fillMaxSize().clipToBounds()) {
        if (range == null && marker != null) {
            val centerX = viewportWidthPx / 2f
            val x = centerX + ((marker.timeMs - filmstripCenterTimeMs).toFloat() / stepMs.toFloat()) * slotWidthPx
            if (x in 0f..viewportWidthPx) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawLine(
                        color = marker.color,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = marker.color,
                        radius = 4.dp.toPx(),
                        center = Offset(x, 4.dp.toPx()),
                    )
                }
            }
            return@Box
        }

        if (range == null) return@Box

        val bounds = filmstripRangeOverlayBoundsPx(
            startMs = range.startMs,
            endMs = range.endMs,
            centerTimeMs = filmstripCenterTimeMs,
            stepMs = stepMs,
            slotWidthPx = slotWidthPx,
            viewportWidthPx = viewportWidthPx,
        ) ?: return@Box

        val startX = bounds.first
        val endX = bounds.second

        Canvas(modifier = Modifier.fillMaxSize()) {
            val left = startX.coerceIn(0f, size.width)
            val right = endX.coerceIn(0f, size.width)
            if (right > left) {
                drawRect(
                    color = range.color.copy(alpha = 0.18f),
                    topLeft = Offset(left, 0f),
                    size = Size(right - left, size.height),
                )
                val borderPx = 2.5.dp.toPx()
                drawRect(
                    color = range.color,
                    topLeft = Offset(left, 0f),
                    size = Size(right - left, borderPx),
                )
                drawRect(
                    color = range.color,
                    topLeft = Offset(left, size.height - borderPx),
                    size = Size(right - left, borderPx),
                )
            }
        }

        if (startX in -handleTouchWidthPx..(viewportWidthPx + handleTouchWidthPx)) {
            val visualLeftPx = startX - handleVisualWidthPx
            val touchLeftPx = visualLeftPx + (handleVisualWidthPx - handleTouchWidthPx) / 2f
            FilmstripTrimHandle(
                range = range,
                endpoint = RangeEndpoint.START,
                offsetXPx = touchLeftPx,
                stepMs = stepMs,
                slotWidthPx = slotWidthPx,
                durationMs = durationMs,
                onEndpointDrag = onEndpointDrag,
            )
        }

        if (endX in -handleTouchWidthPx..(viewportWidthPx + handleTouchWidthPx)) {
            val visualLeftPx = endX
            val touchLeftPx = visualLeftPx + (handleVisualWidthPx - handleTouchWidthPx) / 2f
            FilmstripTrimHandle(
                range = range,
                endpoint = RangeEndpoint.END,
                offsetXPx = touchLeftPx,
                stepMs = stepMs,
                slotWidthPx = slotWidthPx,
                durationMs = durationMs,
                onEndpointDrag = onEndpointDrag,
            )
        }
    }
}

@Composable
private fun FilmstripTrimHandle(
    range: GalleryTimelineRange,
    endpoint: RangeEndpoint,
    offsetXPx: Float,
    stepMs: Long,
    slotWidthPx: Float,
    durationMs: Long,
    onEndpointDrag: (id: String, endpoint: RangeEndpoint, targetMs: Long, committed: Boolean) -> Unit,
) {
    val valueMs = if (endpoint == RangeEndpoint.START) range.startMs else range.endMs
    var dragMs by remember(range.id, endpoint) { mutableStateOf<Long?>(null) }
    val latestDrag by rememberUpdatedState(onEndpointDrag)
    val safeDuration = durationMs.coerceAtLeast(1L)

    val shape = if (endpoint == RangeEndpoint.START) {
        RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp)
    } else {
        RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp)
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(offsetXPx.roundToInt(), 0) }
            .width(HANDLE_TOUCH_WIDTH)
            .fillMaxHeight()
            .pointerInput(range.id, endpoint, stepMs, slotWidthPx, safeDuration) {
                val msPerPx = stepMs.toFloat() / slotWidthPx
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
        Box(
            modifier = Modifier
                .width(HANDLE_VISUAL_WIDTH)
                .fillMaxHeight()
                .background(color = range.color, shape = shape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(18.dp)
                    .background(color = Color.Black.copy(alpha = 0.72f), shape = RoundedCornerShape(999.dp))
            )
        }
    }
}

private val HANDLE_VISUAL_WIDTH = 14.dp
private val HANDLE_TOUCH_WIDTH = 36.dp
