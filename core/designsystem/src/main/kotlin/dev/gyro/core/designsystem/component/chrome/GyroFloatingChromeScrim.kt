package dev.gyro.core.designsystem.component.chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * Bottom fade layer behind the floating navigation (mirror of [GyroTopChromeScrim]).
 *
 * Sits above content and below the floating bottom bar:
 * - the bottom safe area and the floating sink gap (solidHeight) keep 100% page background so content does not get stuck in the gap under the pill;
 * - upward it fades smoothly to fully transparent across the floating pill height, instead of spilling a large dark haze above the list.
 */
@Composable
fun GyroFloatingChromeScrim(
    modifier: Modifier = Modifier,
    height: Dp? = null,
    solidHeight: Dp? = null,
) {
    val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 24dp sink + 56dp pill = 80dp; a 28dp upward fade buffer aligns exactly with ContentBottomClearance (108dp)
    val resolvedTotalHeight = height ?: (navBarHeight + 108.dp)
    val resolvedSolidHeight = solidHeight ?: (navBarHeight + 24.dp)

    val bottomColor = GyroColors.Background
    val solidRatio =
        if (resolvedTotalHeight > 0.dp) {
            (resolvedSolidHeight / resolvedTotalHeight).coerceIn(0f, 0.90f)
        } else {
            0.3f
        }
    val fadeSpan = (1f - solidRatio).coerceAtLeast(0.05f)

    val colorStops =
        arrayOf(
            0.0f to Color.Transparent,
            fadeSpan * 0.28f to bottomColor.copy(alpha = 0.30f),
            fadeSpan * 0.62f to bottomColor.copy(alpha = 0.76f),
            fadeSpan to bottomColor,
            1.0f to bottomColor,
        )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(resolvedTotalHeight)
            .background(Brush.verticalGradient(colorStops = colorStops)),
    )
}
