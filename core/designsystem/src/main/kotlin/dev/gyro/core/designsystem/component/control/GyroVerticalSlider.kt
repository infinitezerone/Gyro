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
 * Minimum dispatch interval while dragging: downstream work is filter-graph rebuild / JNI property write / disk save, far more expensive than drawing.
 * 50ms stays responsive while capping dispatches at about 20/s. Shared by vertical faders and horizontal stepper rows.
 */
internal const val SLIDER_EMIT_INTERVAL_MS = 50L

/**
 * Vertical fine-tune slider designed for side-by-side faders such as equalizer bands.
 * Bipolar visual: fills from the center line toward the thumb, positive upward and negative downward;
 * a horizontal tick at [snapValue] (usually 0); double tap to return to [snapValue].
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

    // Neither Canvas draw lambdas nor pointerInput scopes can read @Composable theme values, so capture them during composition.
    val trackColor = GyroColors.PanelTrack
    val fillColor = GyroColors.Primary
    // The 0dB center line is the fader's only reference; TextMuted at 55% is nearly invisible on a 132dp track.
    val tickColor = GyroColors.TextSecondary.copy(alpha = 0.55f)
    val thumbBorderColor = GyroColors.PanelCard
    val thumbColor = GyroColors.PrimaryLight
    val padPx = with(LocalDensity.current) { 6.dp.toPx() }

    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    // Local value while dragging: the engine confirmation round-trip lags, so a thumb following value directly would trail the finger.
    var dragValue by remember { mutableStateOf<Float?>(null) }
    var lastEmitAtMs by remember { mutableLongStateOf(0L) }
    val displayValue = dragValue ?: value

    // Every step change dispatches would rebuild the whole audio filter graph, so throttle; on release force the final value through.
    fun emit(resolved: Float, immediate: Boolean) {
        dragValue = resolved
        val now = SystemClock.uptimeMillis()
        if (immediate || now - lastEmitAtMs >= SLIDER_EMIT_INTERVAL_MS) {
            lastEmitAtMs = now
            latestOnValueChange(resolved)
        }
    }

    // Hand control back once the engine round-trip arrives; ignore round-trips during a drag so the thumb is not pulled down mid-drag.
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
        // A release inside the throttle window or a scroll-cancelled drag must still flush the last drag value and fire the finished callback.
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

        // Track
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(centerX - trackWidthPx / 2f, padPx),
            size = Size(trackWidthPx, usableHeight),
            cornerRadius = corner,
        )

        // Bipolar fill: from the center line to the thumb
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

        // Center tick (0 position)
        val tickHeightPx = 1.5.dp.toPx()
        drawRoundRect(
            color = tickColor,
            topLeft = Offset(centerX - trackWidthPx, centerTickY - tickHeightPx / 2f),
            size = Size(trackWidthPx * 2f, tickHeightPx),
            cornerRadius = corner,
        )

        // Thumb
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
