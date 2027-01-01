package dev.gyro.core.designsystem.component.control
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * Floating capsule container (GyroCapsuleContainer).
 *
 * The shared backing recipe for player control layers (faux frosted glass, zero blur cost, works on every API level):
 * - fills [GyroColors.OverlayFill] (black 55%) with a 1px [GyroColors.OverlayStroke] highlight;
 * - soft shadow (8dp by default) gives the 'floating over video' depth;
 * - full capsule radius (100%) by default; wide panels can pass a custom [shape] (e.g. a 24dp rounded rect).
 */
@Composable
fun GyroCapsuleContainer(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(100),
    elevation: Dp = 8.dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = GyroColors.OverlayFill,
        contentColor = Color.White,
        border = BorderStroke(0.5.dp, GyroColors.OverlayStroke),
        shadowElevation = elevation,
        content = content
    )
}
