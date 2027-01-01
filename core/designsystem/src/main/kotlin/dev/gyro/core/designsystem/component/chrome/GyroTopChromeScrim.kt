package dev.gyro.core.designsystem.component.chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * Fade scrim behind the top navigation and status bar (following the MiniBgm spec).
 *
 * Sits above content and below top bar controls:
 * - the top safe area (solidHeight, covering the status bar by default) keeps 100% page background so status bar and top bar elements keep clear contrast;
 * - below it a smooth multi-stop fade lets scrolling list content dissolve upward into the floating top bar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroTopChromeScrim(
    modifier: Modifier = Modifier,
    height: Dp? = null,
    solidHeight: Dp? = null,
    scrimAlpha: Float = 1f,
    scrimAlphaProvider: (() -> Float)? = null,
) {
    val statusBarHeight =
        WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val topBarHeight = GyroFloatingPageScaffoldDefaults.TopBarHeight
    val fadeTailHeight = GyroFloatingPageScaffoldDefaults.TopScrimFadeTail

    val resolvedTotalHeight = height ?: (statusBarHeight + topBarHeight + fadeTailHeight)
    // Cover status bar + upper TopBar body (title/icon center) in solid background so scrolled
    // content fades out completely before reaching the middle of the TopBar text/buttons.
    val resolvedSolidHeight = solidHeight ?: (statusBarHeight + 44.dp)

    val topColor = GyroColors.Background

    val solidRatio =
        if (resolvedTotalHeight > 0.dp) {
            (resolvedSolidHeight / resolvedTotalHeight).coerceIn(0f, 0.90f)
        } else {
            0.4f
        }

    val fadeSpan = (1f - solidRatio).coerceAtLeast(0.05f)
    val colorStops =
        arrayOf(
            0.0f to topColor,
            solidRatio to topColor,
            solidRatio + fadeSpan * 0.38f to topColor.copy(alpha = 0.76f),
            solidRatio + fadeSpan * 0.72f to topColor.copy(alpha = 0.30f),
            1.0f to Color.Transparent,
        )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(resolvedTotalHeight)
            .graphicsLayer {
                alpha = (scrimAlphaProvider?.invoke() ?: scrimAlpha).coerceIn(0f, 1f)
            }
            .background(Brush.verticalGradient(colorStops = colorStops)),
    )
}
