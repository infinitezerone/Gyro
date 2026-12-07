package dev.gyro.feature.player.component.sheet.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.time.formatDuration
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

internal enum class RangeEndpoint { START, END }

internal const val VIDEO_RANGE_SLIDER_TEST_TAG = "video_range_slider"

/**
 * 播中「跳过片头/片尾」与「A-B 循环」共用的区间滑块控件：
 * - 复用 Gyro 细轨滑块视觉（4dp 轨道、高亮区间段、7→9dp 焦点手柄、伴随端点标记与可选播放头）；
 * - 内置防回弹状态机：抬手后保持本地值直到外部异步状态回推到位，彻底消除松手抖动；
 * - 拖动中仅通过 [onDragPreviewMs] 实时刷新时间读数，松手或点按抬起才触发一次 [onCommitMs]。
 */
@Composable
internal fun VideoRangeSlider(
    windowStartMs: Long,
    windowEndMs: Long,
    rangeStartMs: Long?,
    rangeEndMs: Long?,
    focusedEndpoint: RangeEndpoint,
    focusedValueMs: Long,
    padHours: Boolean,
    onDragPreviewMs: (Long?) -> Unit,
    onCommitMs: (Long) -> Boolean,
    modifier: Modifier = Modifier,
    playheadMs: Long? = null,
    centerCaption: String? = null,
    enabled: Boolean = true,
) {
    val safeEnd = windowEndMs.coerceAtLeast(windowStartMs)
    val span = (safeEnd - windowStartMs).coerceAtLeast(1L)

    var isDragging by remember { mutableStateOf(false) }
    var localMs by remember { mutableStateOf<Long?>(null) }

    val latestOnDragPreview by rememberUpdatedState(onDragPreviewMs)
    val latestOnCommit by rememberUpdatedState(onCommitMs)
    val latestFocusedValue by rememberUpdatedState(focusedValueMs)

    LaunchedEffect(focusedEndpoint) {
        if (!isDragging && localMs != null) {
            localMs = null
            latestOnDragPreview(null)
        }
    }

    LaunchedEffect(focusedValueMs, rangeStartMs, rangeEndMs) {
        if (!isDragging && localMs != null) {
            localMs = null
            latestOnDragPreview(null)
        }
    }

    val displayFocusedMs = (localMs ?: focusedValueMs).coerceIn(windowStartMs, safeEnd)
    val effectiveStartMs = if (focusedEndpoint == RangeEndpoint.START && localMs != null) {
        displayFocusedMs
    } else {
        rangeStartMs
    }
    val effectiveEndMs = if (focusedEndpoint == RangeEndpoint.END && localMs != null) {
        displayFocusedMs
    } else {
        rangeEndMs
    }

    val thumbRadiusDp by animateFloatAsState(
        targetValue = if (isDragging) 9f else 7f,
        animationSpec = tween(120),
        label = "rangeSliderThumbRadius",
    )

    val trackColor = GyroColors.PanelTrack
    val highlightColor = GyroColors.Primary
    val thumbColor = GyroColors.PrimaryLight
    val thumbBorderColor = GyroColors.PanelCard
    val companionColor = GyroColors.Primary.copy(alpha = 0.72f)
    val playheadColor = GyroColors.TextSecondary.copy(alpha = 0.8f)

    fun resolveAtX(xPx: Float, totalWidthPx: Float, thumbPadPx: Float): Long {
        val usable = (totalWidthPx - thumbPadPx * 2f).coerceAtLeast(1f)
        val fraction = ((xPx - thumbPadPx) / usable).coerceIn(0f, 1f)
        return (windowStartMs + (fraction * span).roundToLong()).coerceIn(windowStartMs, safeEnd)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag(VIDEO_RANGE_SLIDER_TEST_TAG)
                .pointerInput(windowStartMs, safeEnd, enabled) {
                    if (!enabled || safeEnd <= windowStartMs) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val pad = 9.dp.toPx()
                        isDragging = true
                        val initial = resolveAtX(down.position.x, size.width.toFloat(), pad)
                        localMs = initial
                        latestOnDragPreview(initial)

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            val moved = resolveAtX(change.position.x, size.width.toFloat(), pad)
                            localMs = moved
                            latestOnDragPreview(moved)
                        }

                        isDragging = false
                        val finalMs = localMs
                        if (finalMs != null) {
                            val accepted = latestOnCommit(finalMs)
                            if (!accepted || finalMs == latestFocusedValue) {
                                localMs = null
                                latestOnDragPreview(null)
                            }
                        }
                    }
                },
        ) {
            val pad = 9.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val trackHeight = 4.dp.toPx()
            val trackTop = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            fun xOf(ms: Long): Float {
                val f = ((ms - windowStartMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                return pad + f * usable
            }

            // 底轨
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(pad, trackTop),
                size = Size(usable, trackHeight),
                cornerRadius = corner,
            )

            // 高亮区间
            if (effectiveStartMs != null && effectiveEndMs != null) {
                val x1 = xOf(min(effectiveStartMs, effectiveEndMs))
                val x2 = xOf(max(effectiveStartMs, effectiveEndMs))
                drawRoundRect(
                    color = highlightColor,
                    topLeft = Offset(x1, trackTop),
                    size = Size((x2 - x1).coerceAtLeast(trackHeight), trackHeight),
                    cornerRadius = corner,
                )
            }

            // 播放头（A-B 循环时显示实时播放位置）
            if (playheadMs != null && safeEnd > windowStartMs) {
                val px = xOf(playheadMs.coerceIn(windowStartMs, safeEnd))
                val headW = 2.dp.toPx()
                val headH = 12.dp.toPx()
                drawRoundRect(
                    color = playheadColor,
                    topLeft = Offset(px - headW / 2f, centerY - headH / 2f),
                    size = Size(headW, headH),
                    cornerRadius = CornerRadius(headW / 2f, headW / 2f),
                )
            }

            // 非焦点伴随端点小圆点
            val companionMs = if (focusedEndpoint == RangeEndpoint.START) effectiveEndMs else effectiveStartMs
            if (companionMs != null) {
                drawCircle(
                    color = companionColor,
                    radius = 4.dp.toPx(),
                    center = Offset(xOf(companionMs), centerY),
                )
            }

            // 焦点可拖手柄
            if (safeEnd > windowStartMs) {
                val thumbX = xOf(displayFocusedMs)
                val r = thumbRadiusDp.dp.toPx()
                drawCircle(
                    color = thumbColor,
                    radius = r,
                    center = Offset(thumbX, centerY),
                )
                drawCircle(
                    color = thumbBorderColor,
                    radius = r,
                    center = Offset(thumbX, centerY),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatDuration(windowStartMs, padHours = padHours),
                fontSize = 11.sp,
                color = GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            if (!centerCaption.isNullOrBlank()) {
                Text(
                    text = centerCaption,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.PrimaryLight,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Text(
                text = formatDuration(safeEnd, padHours = padHours),
                fontSize = 11.sp,
                color = GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

/**
 * 跳过片头/片尾与 A-B 循环共用的可切换端点焦点卡。
 */
@Composable
internal fun RangeEndpointCard(
    label: String,
    timeText: String,
    focused: Boolean,
    hasValue: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (focused) GyroColors.Primary.copy(alpha = 0.14f) else GyroColors.SurfaceVariant,
        border = if (focused) BorderStroke(1.dp, GyroColors.PrimaryLight) else null,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = if (focused) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            )
            Text(
                text = timeText,
                fontSize = 14.sp,
                fontWeight = if (hasValue || focused) FontWeight.SemiBold else FontWeight.Normal,
                color = if (hasValue) GyroColors.TextPrimary else GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}
