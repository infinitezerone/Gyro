package dev.gyro.feature.player

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.component.chrome.GyroWindowWidthClass
import dev.gyro.core.designsystem.component.chrome.rememberGyroWindowMetrics
import dev.gyro.feature.player.component.rememberLandscapeHorizontalInset

/**
 * 播放器窗口布局单一事实来源：在 [PlayerScreen] 顶层统一计算，
 * 所有叠加层（控制栏、HUD、精准选帧胶卷、面板与手势保护区）直接消费此布局对象，
 * 避免各自重复判断横竖屏或平板/折叠屏安全内边距而产生几何不一致。
 */
@Immutable
data class PlayerWindowLayout(
    val isLandscape: Boolean = false,
    val isLargeScreen: Boolean = false,
    val landscapeHorizontalInset: Dp = 0.dp,
) {
    val showOrientationToggle: Boolean
        get() = !isLargeScreen
}

@Composable
internal fun rememberPlayerWindowLayout(
    configuration: Configuration = LocalConfiguration.current,
): PlayerWindowLayout {
    val windowMetrics = rememberGyroWindowMetrics()
    val isLargeScreen = windowMetrics.isLargeScreen
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        windowMetrics.widthClass != GyroWindowWidthClass.Compact
    val landscapeHorizontalInset = if (isLandscape) rememberLandscapeHorizontalInset() else 0.dp
    return PlayerWindowLayout(
        isLandscape = isLandscape,
        isLargeScreen = isLargeScreen,
        landscapeHorizontalInset = landscapeHorizontalInset,
    )
}
