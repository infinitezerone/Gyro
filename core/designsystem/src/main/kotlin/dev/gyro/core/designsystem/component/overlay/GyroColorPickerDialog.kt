package dev.gyro.core.designsystem.component.overlay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import kotlin.math.roundToInt
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow

/** Complete valid hex in `#RRGGBB` or `#AARRGGBB` form (`#` optional). */
private val HEX_COLOR_REGEX = Regex("^#?(?:[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

/** Parses mpv-style `#RRGGBB` / `#AARRGGBB` hex into a Compose [Color]; falls back on bad input. */
fun parseGyroHexColor(hex: String, fallback: Color): Color {
    val clean = hex.trim().removePrefix("#")
    val value = clean.toLongOrNull(16) ?: return fallback
    return when (clean.length) {
        8 -> Color(value.toInt())
        6 -> Color(0xFF000000L or value)
        else -> fallback
    }
}

/** Formats a [Color] as an 8-digit `#AARRGGBB` string (mpv `sub-color` style). */
fun formatGyroHexColor(color: Color): String {
    val argb = (color.alpha * 255f).roundToInt().coerceIn(0, 255) shl 24 or
        ((color.red * 255f).roundToInt().coerceIn(0, 255) shl 16) or
        ((color.green * 255f).roundToInt().coerceIn(0, 255) shl 8) or
        (color.blue * 255f).roundToInt().coerceIn(0, 255)
    return "#%08X".format(argb)
}

/**
 * Classic color picker dialog: hue bar + saturation x brightness 2D gradient panel + opacity slider,
 * with a live preview swatch and hex readout; confirms with `#AARRGGBB`.
 * Reused by both the player subtitle style and the global subtitle default style.
 */
@Composable
fun GyroColorPickerDialog(
    title: String,
    initialColorHex: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val initial = parseGyroHexColor(initialColorHex, Color.White)
    val initialHsv = remember(initialColorHex) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var alpha by remember { mutableFloatStateOf(initial.alpha) }
    val hexState = rememberTextFieldState(initialText = formatGyroHexColor(initial))
    var hexFocused by remember { mutableStateOf(false) }

    val currentColor = Color.hsv(hue = hue, saturation = saturation, value = value, alpha = alpha)

    // Sync the hex field while dragging the picker; do not write back while the user is typing, to avoid interrupting the cursor.
    LaunchedEffect(currentColor, hexFocused) {
        if (!hexFocused) {
            val formatted = formatGyroHexColor(currentColor)
            if (hexState.text.toString() != formatted) {
                hexState.setTextAndPlaceCursorAtEnd(formatted)
            }
        }
    }

    LaunchedEffect(hexState) {
        snapshotFlow { hexState.text.toString() }.collect { sanitized ->
            if (!hexFocused || !HEX_COLOR_REGEX.matches(sanitized)) return@collect
            val parsed = parseGyroHexColor(sanitized, currentColor)
            val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(parsed.toArgb(), it) }
            hue = hsv[0]
            saturation = hsv[1]
            value = hsv[2]
            alpha = parsed.alpha
        }
    }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = GyroColors.TextPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Preview swatch: layered on a dark backdrop so both light and translucent colors stay visible
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(GyroColors.PanelTrack, RoundedCornerShape(10.dp))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .background(currentColor, RoundedCornerShape(6.dp)),
                    )
                }

                GyroTextField(
                    state = hexState,
                    inputTransformation = InputTransformation {
                        val filtered = buildString {
                            for (ch in asCharSequence()) {
                                if (ch == '#' || ch.isDigit() || ch in 'a'..'f' || ch in 'A'..'F') {
                                    append(ch)
                                    if (length == 9) break
                                }
                            }
                        }
                        if (!asCharSequence().contentEquals(filtered)) {
                            replace(0, length, filtered)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { hexFocused = it.isFocused },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                )

                SaturationValuePanel(
                    hue = hue,
                    saturation = saturation,
                    value = value,
                    onChange = { s, v ->
                        saturation = s
                        value = v
                    },
                )

                HueBar(hue = hue, onHueChange = { hue = it })

                GyroFineTuneSliderRow(
                    label = stringResource(R.string.color_channel_alpha),
                    valueText = "${(alpha * 255f).roundToInt()}",
                    value = alpha * 255f,
                    valueRange = 0f..255f,
                    step = 1f,
                    isModified = (alpha * 255f).roundToInt() != 255,
                    onValueChange = { alpha = (it.roundToInt().coerceIn(0, 255)) / 255f },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(formatGyroHexColor(currentColor)) }) {
                Text(stringResource(R.string.action_confirm), color = GyroColors.PrimaryLight)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
        },
    )
}

/**
 * Saturation (horizontal) x brightness (vertical) 2D gradient panel: base is the current hue,
 * overlaid with vertical black-to-transparent (brightness) and horizontal white-to-transparent (saturation), the classic system picker style.
 */
@Composable
private fun SaturationValuePanel(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (saturation: Float, value: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var panelSize by remember { mutableStateOf(IntSize.Zero) }

    fun updateFromPosition(position: Offset) {
        if (panelSize.width <= 0 || panelSize.height <= 0) return
        onChange(
            (position.x / panelSize.width).coerceIn(0f, 1f),
            1f - (position.y / panelSize.height).coerceIn(0f, 1f),
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(8.dp))
            .onSizeChanged { panelSize = it }
            .pointerInput(hue) {
                detectDragGestures(
                    onDragStart = { updateFromPosition(it) },
                    onDrag = { change, _ -> updateFromPosition(change.position) },
                )
            },
    ) {
        drawRect(Color.hsv(hue = hue, saturation = 1f, value = 1f))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))

        val thumbRadius = 10.dp.toPx()
        val center = Offset(
            x = saturation * size.width,
            y = (1f - value) * size.height,
        )
        drawCircle(Color.White, radius = thumbRadius, center = center, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(Color.Black, radius = thumbRadius, center = center, style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Rainbow hue bar: horizontal 0-360 degree gradient; drag to change hue. */
@Composable
private fun HueBar(
    hue: Float,
    onHueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var barWidth by remember { mutableIntStateOf(0) }

    fun updateFromPosition(position: Offset) {
        if (barWidth <= 0) return
        onHueChange((position.x / barWidth * 360f).coerceIn(0f, 360f))
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .clip(RoundedCornerShape(12.dp))
            .onSizeChanged { barWidth = it.width }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { updateFromPosition(it) },
                    onDrag = { change, _ -> updateFromPosition(change.position) },
                )
            },
    ) {
        val hueStops = listOf(0f, 1f / 6f, 2f / 6f, 3f / 6f, 4f / 6f, 5f / 6f, 1f).map { stop ->
            stop to Color.hsv(hue = stop * 360f, saturation = 1f, value = 1f)
        }
        drawRect(Brush.horizontalGradient(*hueStops.toTypedArray()))

        val center = Offset(x = hue / 360f * size.width, y = size.height / 2f)
        val thumbRadius = size.height / 2f - 2.dp.toPx()
        drawCircle(Color.White, radius = thumbRadius, center = center, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(Color.Black, radius = thumbRadius, center = center, style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
