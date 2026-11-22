package dev.gyro.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * 悬浮导航背后的底部渐隐层（参考 MiniBgm 规范）。
 *
 * 位于内容层之上、悬浮底栏之下；
 * 从下方的页面底色平滑向上过渡为完全透明，使向下穿行的列表内容自然慢慢被遮挡，
 * 同时温润托起悬浮在最前方的无边框实体 Dock 药丸。
 */
@Composable
fun GyroFloatingChromeScrim(
    modifier: Modifier = Modifier,
    height: Dp = 136.dp,
) {
    val bottomColor = GyroColors.Background
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        bottomColor.copy(alpha = 0.18f),
                        bottomColor.copy(alpha = 0.58f),
                        bottomColor.copy(alpha = 0.90f),
                        bottomColor,
                    ),
                ),
            ),
    )
}
