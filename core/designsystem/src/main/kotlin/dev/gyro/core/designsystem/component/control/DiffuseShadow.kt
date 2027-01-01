package dev.gyro.core.designsystem.component.control
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * Wrapper around modern Compose native [dropShadow] (following the MiniBgm spec).
 *
 * Calls Compose 1.9+ native [androidx.compose.ui.draw.dropShadow] and [Shadow] directly:
 * - [color]: shadow base color;
 * - [alpha]: shadow opacity;
 * - [blur]: Gaussian blur radius;
 * - [offsetY] / [offsetX]: vertical and horizontal offsets;
 * - [spread]: spread size.
 */
fun Modifier.diffuseDropShadow(
    shape: Shape = CircleShape,
    color: Color = Color.Black,
    alpha: Float = 0.08f,
    blur: Dp = 14.dp,
    offsetY: Dp = 4.dp,
    offsetX: Dp = 0.dp,
    spread: Dp = 0.dp,
): Modifier =
    this.dropShadow(
        shape = shape,
        shadow =
            Shadow(
                radius = blur,
                spread = spread,
                color = color,
                alpha = alpha,
                offset = DpOffset(offsetX, offsetY),
            ),
    )

/**
 * ChatGPT / ColorOS 15 style two-layer composite diffuse shadow (Aquamorphic Diffuse Shadow).
 *
 * Built from Compose native [dropShadow] in two layers:
 * layer one: large-radius ambient bloom;
 * layer two: soft close-range key support shadow.
 */
fun Modifier.aquamorphicShadow(
    shape: Shape = CircleShape,
    color: Color = Color.Black,
    isDark: Boolean = false,
    alphaMultiplier: Float = 1f,
): Modifier {
    val factor = alphaMultiplier.coerceIn(0f, 1f)
    if (factor <= 0.01f) return this

    val ambientAlpha = (if (isDark) 0.32f else 0.08f) * factor
    val ambientBlur = if (isDark) 16.dp else 14.dp
    val ambientOffset = if (isDark) 5.dp else 4.dp

    val keyAlpha = (if (isDark) 0.22f else 0.05f) * factor
    val keyBlur = if (isDark) 6.dp else 5.dp
    val keyOffset = if (isDark) 2.dp else 1.5.dp

    return this
        .diffuseDropShadow(
            shape = shape,
            color = color,
            alpha = ambientAlpha,
            blur = ambientBlur,
            offsetY = ambientOffset,
            spread = 1.dp,
        ).diffuseDropShadow(
            shape = shape,
            color = color,
            alpha = keyAlpha,
            blur = keyBlur,
            offsetY = keyOffset,
            spread = 0.dp,
        )
}
