package dev.gyro.core.designsystem.component.control
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
 * 拖动中的最小下发间隔：下游是滤镜图重建 / JNI 属性写入 / 落盘，比渲染贵得多。
 * 50ms 足够跟手，又能把下发次数压到 20/s 量级。竖向推子与横向微调行共用。
 */
internal const val SLIDER_EMIT_INTERVAL_MS = 50L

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
    onValueChangeFinished: ((Float) -> Unit)? = null,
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
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    // 拖动期间的本地值：引擎确认回环有延迟，拇指若直接跟随 value 就会落后于手指。
    var dragValue by remember { mutableStateOf<Float?>(null) }
    var lastEmitAtMs by remember { mutableLongStateOf(0L) }
    val displayValue = dragValue ?: value

    // 每次跨档都下发会重建成串的音频滤镜图，因此节流；抬手时再强制落地最终值。
    fun emit(resolved: Float, immediate: Boolean) {
        dragValue = resolved
        val now = SystemClock.uptimeMillis()
        if (immediate || now - lastEmitAtMs >= SLIDER_EMIT_INTERVAL_MS) {
            lastEmitAtMs = now
            latestOnValueChange(resolved)
        }
    }

    // 引擎回环到达后交还控制权；拖动期间的回环不回填，避免拇指在拖动中被下拉。
    LaunchedEffect(value) {
        if (!isDragging && dragValue != null) dragValue = null
    }

    fun resolveAtY(yPx: Float, totalHeightPx: Float, immediate: Boolean = false): Float {
        val usable = (totalHeightPx - padPx * 2f).coerceAtLeast(1f)
        val fraction = 1f - ((yPx - padPx) / usable).coerceIn(0f, 1f)
        val raw = valueRange.start + fraction * span
        val resolved = if (snapValue != null && snapThreshold > 0f && abs(raw - snapValue) <= snapThreshold) {
            snapValue
        } else {
            raw
        }
        emit(resolved, immediate)
        return resolved
    }

    fun flushPendingDrag() {
        isDragging = false
        // 节流窗口内抬手或被滚动截断时，最后一次拖动值必须补发并触发完成回调。
        val finalValue = dragValue
        if (finalValue != null) {
            latestOnValueChange(finalValue)
            latestOnValueChangeFinished?.invoke(finalValue)
        }
        lastEmitAtMs = SystemClock.uptimeMillis()
    }

    Canvas(
        modifier = modifier
            .height(GyroDimens.FaderHeight)
            .pointerInput(valueRange, snapValue, snapThreshold) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        resolveAtY(offset.y, size.height.toFloat(), immediate = true)
                    },
                    onDragEnd = {
                        flushPendingDrag()
                    },
                    onDragCancel = {
                        flushPendingDrag()
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        resolveAtY(change.position.y, size.height.toFloat())
                    },
                )
            }
            .pointerInput(valueRange, snapValue, snapThreshold) {
                detectTapGestures(
                    onDoubleTap = {
                        snapValue?.let {
                            emit(it, immediate = true)
                            latestOnValueChangeFinished?.invoke(it)
                        }
                    },
                    onTap = { offset ->
                        val resolved = resolveAtY(offset.y, size.height.toFloat(), immediate = true)
                        latestOnValueChangeFinished?.invoke(resolved)
                    },
                )
            },
    ) {
        val padPx = 6.dp.toPx()
        val trackWidthPx = 4.dp.toPx()
        val usableHeight = (size.height - padPx * 2f).coerceAtLeast(1f)
        val centerX = size.width / 2f
        val fraction = ((displayValue - valueRange.start) / span).coerceIn(0f, 1f)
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
