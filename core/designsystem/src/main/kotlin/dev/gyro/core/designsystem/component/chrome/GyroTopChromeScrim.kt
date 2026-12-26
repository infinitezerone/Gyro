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
 * 顶部导航与状态栏背后的渐隐天幕层（参考 MiniBgm 规范）。
 *
 * 位于内容层之上、顶栏控件之下：
 * - 顶部安全区（solidHeight，默认覆盖状态栏）保持 100% 页面底色，确保状态栏与顶栏元素具有清晰对比度；
 * - 安全区下方衔接平滑的多段衰减渐隐，使向上滚动的列表内容自然滑入消融，与悬浮顶栏融为一体。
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
