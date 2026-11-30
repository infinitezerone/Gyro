package dev.gyro.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import kotlin.math.abs

/**
 * 竖向微调滑杆，为均衡器这类多段并排的「推子」场景设计。
 * 双极视觉：从中线向拇指方向填充，向上为正、向下为负；
 * [snapValue]（通常为 0）处画横向刻度线；双击回到 [snapValue]。
 */
@Composable
fun GyroVerticalSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    snapValue: Float? = null,
    snapThreshold: Float = 0f,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-5f)
    var isDragging by remember { mutableStateOf(false) }
    val thumbRadiusDp by animateFloatAsState(
        targetValue = if (isDragging) 8f else 6f,
        animationSpec = tween(120),
        label = "verticalSliderThumbRadius",
    )

    // Canvas 绘制lambda 与 pointerInput 作用域都不能调用 @Composable 主题读取，先在组合期取好。
    val trackColor = GyroColors.PanelTrack
    val fillColor = GyroColors.Primary
    // 0dB 中线是推子的唯一参照，TextMuted 55% 在 132dp 高的轨道上几乎不可见。
    val tickColor = GyroColors.TextSecondary.copy(alpha = 0.55f)
    val thumbBorderColor = GyroColors.PanelCard
    val thumbColor = GyroColors.PrimaryLight
    val padPx = with(LocalDensity.current) { 6.dp.toPx() }

    val latestOnValueChange by rememberUpdatedState(onValueChange)

    fun resolveAtY(yPx: Float, totalHeightPx: Float) {
        val usable = (totalHeightPx - padPx * 2f).coerceAtLeast(1f)
        val fraction = 1f - ((yPx - padPx) / usable).coerceIn(0f, 1f)
        val raw = valueRange.start + fraction * span
        val resolved = if (snapValue != null && snapThreshold > 0f && abs(raw - snapValue) <= snapThreshold) {
            snapValue
        } else {
            raw
        }
        latestOnValueChange(resolved)
    }

    Canvas(
        modifier = modifier
            .height(GyroDimens.FaderHeight)
            .pointerInput(valueRange, snapValue, snapThreshold) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        resolveAtY(offset.y, size.height.toFloat())
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        resolveAtY(change.position.y, size.height.toFloat())
                    },
                )
            }
            .pointerInput(valueRange, snapValue, snapThreshold) {
                detectTapGestures(
                    onDoubleTap = { snapValue?.let(latestOnValueChange) },
                    onTap = { offset -> resolveAtY(offset.y, size.height.toFloat()) },
                )
            },
    ) {
        val padPx = 6.dp.toPx()
        val trackWidthPx = 4.dp.toPx()
        val usableHeight = (size.height - padPx * 2f).coerceAtLeast(1f)
        val centerX = size.width / 2f
        val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
        val thumbY = size.height - padPx - usableHeight * fraction
        val centerValueFraction = ((snapValue ?: valueRange.start) - valueRange.start) / span
        val centerTickY = size.height - padPx - usableHeight * centerValueFraction.coerceIn(0f, 1f)
        val corner = CornerRadius(trackWidthPx / 2f, trackWidthPx / 2f)

        // 底轨
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(centerX - trackWidthPx / 2f, padPx),
            size = Size(trackWidthPx, usableHeight),
            cornerRadius = corner,
        )

        // 双极填充：从中线到拇指
        val fillTop = minOf(thumbY, centerTickY)
        val fillHeight = abs(thumbY - centerTickY)
        if (fillHeight > 0.5f) {
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(centerX - trackWidthPx / 2f, fillTop),
                size = Size(trackWidthPx, fillHeight),
                cornerRadius = corner,
            )
        }

        // 中线刻度（0 位）
        val tickHeightPx = 1.5.dp.toPx()
        drawRoundRect(
            color = tickColor,
            topLeft = Offset(centerX - trackWidthPx, centerTickY - tickHeightPx / 2f),
            size = Size(trackWidthPx * 2f, tickHeightPx),
            cornerRadius = corner,
        )

        // 拇指
        val thumbRadiusPx = thumbRadiusDp.dp.toPx()
        drawCircle(
            color = thumbBorderColor,
            radius = thumbRadiusPx + 2.dp.toPx(),
            center = Offset(centerX, thumbY),
        )
        drawCircle(
            color = thumbColor,
            radius = thumbRadiusPx,
            center = Offset(centerX, thumbY),
        )
    }
}
