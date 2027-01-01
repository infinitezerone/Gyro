package dev.gyro.core.designsystem.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/** Gyro global corner radius and container shape spec, allowing a future custom theme to adjust roundness everywhere. */
@Immutable
data class GyroShapeSpec(
    val badge: CornerBasedShape = RoundedCornerShape(6.dp),
    val chip: CornerBasedShape = RoundedCornerShape(10.dp),
    val group: CornerBasedShape = RoundedCornerShape(12.dp),
    val card: CornerBasedShape = RoundedCornerShape(16.dp),
    val dialog: CornerBasedShape = RoundedCornerShape(20.dp),
    val sheet: CornerBasedShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
) {
    fun toMaterialShapes(): Shapes = Shapes(
        extraSmall = badge,
        small = chip,
        medium = group,
        large = card,
        extraLarge = dialog,
    )
}

val DefaultGyroShapeSpec = GyroShapeSpec()

val ExpressiveGyroShapeSpec = GyroShapeSpec(
    badge = RoundedCornerShape(8.dp),
    chip = RoundedCornerShape(14.dp),
    group = RoundedCornerShape(20.dp),
    card = RoundedCornerShape(24.dp),
    dialog = RoundedCornerShape(28.dp),
    sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
)

val LocalGyroShapes = staticCompositionLocalOf { DefaultGyroShapeSpec }

object GyroShapes {
    val Badge: CornerBasedShape @Composable @ReadOnlyComposable get() = LocalGyroShapes.current.badge
    val Chip: CornerBasedShape @Composable @ReadOnlyComposable get() = LocalGyroShapes.current.chip
    val Group: CornerBasedShape @Composable @ReadOnlyComposable get() = LocalGyroShapes.current.group
    val Card: CornerBasedShape @Composable @ReadOnlyComposable get() = LocalGyroShapes.current.card
    val Dialog: CornerBasedShape @Composable @ReadOnlyComposable get() = LocalGyroShapes.current.dialog
    val Sheet: CornerBasedShape @Composable @ReadOnlyComposable get() = LocalGyroShapes.current.sheet
}
