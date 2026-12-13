package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.common.RangeEndpoint
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 剪辑软件风格的胶卷包裹框与左右 Handle 精调层：
 * - Spotlight 聚光：区间外压暗、区间内全亮 + 顶部/底部强调色边框
 * - 双竖纹握把 Handle + 拖动时紧贴手指的时间码气泡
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
    padHours: Boolean = false,
    onEndpointDrag: (id: String, endpoint: RangeEndpoint, targetMs: Long, committed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (stepMs <= 0L || slotWidthPx <= 0f || viewportWidthPx <= 0f) return

    val density = LocalDensity.current
    val handleVisualWidthPx = with(density) { HANDLE_VISUAL_WIDTH.toPx() }
    val handleTouchWidthPx = with(density) { HANDLE_TOUCH_WIDTH.toPx() }
    val bubbleEstimatedWidthPx = with(density) { (if (padHours) 68.dp else 54.dp).toPx() }
    var activeDragBubble by remember(range?.id) { mutableStateOf<Pair<Long, Float>?>(null) }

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
        )

        if (bounds == null) {
            // 区间完全在视口外：整条胶卷统一压暗以示处于未选中片段外
            val outsideX = if (range.endMs < filmstripCenterTimeMs) 0f else viewportWidthPx
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    color = Color.Black.copy(alpha = SPOTLIGHT_DIM_ALPHA),
                    topLeft = Offset.Zero,
                    size = size,
                )
            }
            if (outsideX < 0f) return@Box
            return@Box
        }

        val startX = bounds.first
        val endX = bounds.second

        Canvas(modifier = Modifier.fillMaxSize()) {
            val left = startX.coerceIn(0f, size.width)
            val right = endX.coerceIn(0f, size.width)
            val dimColor = Color.Black.copy(alpha = SPOTLIGHT_DIM_ALPHA)
            if (left > 0f) {
                drawRect(
                    color = dimColor,
                    topLeft = Offset.Zero,
                    size = Size(left, size.height),
                )
            }
            if (right < size.width) {
                drawRect(
                    color = dimColor,
                    topLeft = Offset(right, 0f),
                    size = Size(size.width - right, size.height),
                )
            }
            if (right > left) {
                drawRect(
                    color = range.color.copy(alpha = 0.08f),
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
                anchorCenterXPx = startX - handleVisualWidthPx / 2f,
                stepMs = stepMs,
                slotWidthPx = slotWidthPx,
                durationMs = durationMs,
                onDragBubbleChanged = { activeDragBubble = it },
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
                anchorCenterXPx = endX + handleVisualWidthPx / 2f,
                stepMs = stepMs,
                slotWidthPx = slotWidthPx,
                durationMs = durationMs,
                onDragBubbleChanged = { activeDragBubble = it },
                onEndpointDrag = onEndpointDrag,
            )
        }

        activeDragBubble?.let { (timeMs, centerXPx) ->
            val maxLeft = (viewportWidthPx - bubbleEstimatedWidthPx).coerceAtLeast(0f)
            val clampedX = (centerXPx - bubbleEstimatedWidthPx / 2f).coerceIn(4f, maxLeft - 4f)
            val tokens = GyroPlayer.Tokens
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = tokens.hudFill,
                border = BorderStroke(0.8.dp, range.color),
                modifier = Modifier
                    .offset { IntOffset(clampedX.roundToInt(), 6) }
                    .height(22.dp),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = formatDuration(timeMs, padHours = padHours),
                        style = TextStyle(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.ink,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun FilmstripTrimHandle(
    range: GalleryTimelineRange,
    endpoint: RangeEndpoint,
    offsetXPx: Float,
    anchorCenterXPx: Float,
    stepMs: Long,
    slotWidthPx: Float,
    durationMs: Long,
    onDragBubbleChanged: (Pair<Long, Float>?) -> Unit,
    onEndpointDrag: (id: String, endpoint: RangeEndpoint, targetMs: Long, committed: Boolean) -> Unit,
) {
    val valueMs = if (endpoint == RangeEndpoint.START) range.startMs else range.endMs
    var dragMs by remember(range.id, endpoint) { mutableStateOf<Long?>(null) }
    val latestDrag by rememberUpdatedState(onEndpointDrag)
    val latestAnchorX by rememberUpdatedState(anchorCenterXPx)
    val latestBubble by rememberUpdatedState(onDragBubbleChanged)
    val safeDuration = durationMs.coerceAtLeast(1L)
    val gripColor = GyroPlayer.Tokens.hudInvertedInk

    val shape = if (endpoint == RangeEndpoint.START) {
        RoundedCornerShape(topStart = 7.dp, bottomStart = 7.dp)
    } else {
        RoundedCornerShape(topEnd = 7.dp, bottomEnd = 7.dp)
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
                        val initial = if (endpoint == RangeEndpoint.START) range.startMs else range.endMs
                        dragMs = initial
                        latestBubble(initial to latestAnchorX)
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val next = ((dragMs ?: valueMs) + (dragAmount * msPerPx).roundToLong())
                            .coerceIn(0L, safeDuration)
                        dragMs = next
                        latestBubble(next to latestAnchorX)
                        latestDrag(range.id, endpoint, next, false)
                    },
                    onDragEnd = {
                        dragMs?.let { latestDrag(range.id, endpoint, it, true) }
                        dragMs = null
                        latestBubble(null)
                    },
                    onDragCancel = {
                        dragMs?.let { latestDrag(range.id, endpoint, it, true) }
                        dragMs = null
                        latestBubble(null)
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
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .height(16.dp)
                        .background(color = gripColor.copy(alpha = 0.78f), shape = RoundedCornerShape(999.dp))
                )
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .height(16.dp)
                        .background(color = gripColor.copy(alpha = 0.78f), shape = RoundedCornerShape(999.dp))
                )
            }
        }
    }
}

private const val SPOTLIGHT_DIM_ALPHA = 0.48f
private val HANDLE_VISUAL_WIDTH = 16.dp
private val HANDLE_TOUCH_WIDTH = 36.dp
