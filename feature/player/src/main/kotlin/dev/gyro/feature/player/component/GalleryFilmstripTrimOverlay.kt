package dev.gyro.feature.player.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/**
 * Purely visual range indicator layer over the filmstrip:
 * - Spotlight: dims outside the range, fully bright inside + accent borders top/bottom + start/end boundary lines
 * - Single-point markers: draws a vertical line at the corresponding frame when only A or only B is set
 *
 * The center time is read only during the `Canvas` draw phase, with zero recomposition while scrolling or playing.
 */
@Composable
internal fun GalleryFilmstripTrimOverlay(
    range: GalleryTimelineRange?,
    marker: GalleryTimelineMarker?,
    centerTimeMsProvider: () -> Long,
    stepMs: Long,
    slotWidthPx: Float,
    modifier: Modifier = Modifier,
) {
    if (stepMs <= 0L || slotWidthPx <= 0f) return

    Canvas(modifier = modifier.fillMaxSize().clipToBounds()) {
        val centerTimeMs = centerTimeMsProvider()
        if (range == null && marker != null) {
            val centerX = size.width / 2f
            val x = centerX + ((marker.timeMs - centerTimeMs).toFloat() / stepMs.toFloat()) * slotWidthPx
            if (x in 0f..size.width) {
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
            return@Canvas
        }

        if (range == null) return@Canvas

        val bounds = filmstripRangeOverlayBoundsPx(
            startMs = range.startMs,
            endMs = range.endMs,
            centerTimeMs = centerTimeMs,
            stepMs = stepMs,
            slotWidthPx = slotWidthPx,
            viewportWidthPx = size.width,
        )

        val dimColor = Color.Black.copy(alpha = SPOTLIGHT_DIM_ALPHA)
        if (bounds == null) {
            drawRect(color = dimColor, topLeft = Offset.Zero, size = size)
            return@Canvas
        }

        val startX = bounds.first
        val endX = bounds.second
        val left = startX.coerceIn(0f, size.width)
        val right = endX.coerceIn(0f, size.width)

        if (left > 0f) {
            drawRect(color = dimColor, topLeft = Offset.Zero, size = Size(left, size.height))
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

        val edgeWidthPx = 3.dp.toPx()
        if (startX in 0f..size.width) {
            drawLine(
                color = range.color,
                start = Offset(startX, 0f),
                end = Offset(startX, size.height),
                strokeWidth = edgeWidthPx,
            )
        }
        if (endX in 0f..size.width) {
            drawLine(
                color = range.color,
                start = Offset(endX, 0f),
                end = Offset(endX, size.height),
                strokeWidth = edgeWidthPx,
            )
        }
    }
}

private const val SPOTLIGHT_DIM_ALPHA = 0.48f
