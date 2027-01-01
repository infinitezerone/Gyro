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
 * Single source of truth for player window layout: computed once at the top of [PlayerScreen];
 * all overlays (control bar, HUD, frame-step filmstrip, panels and gesture guard zones) consume this layout object directly,
 * avoiding inconsistent geometry from each re-deriving orientation or tablet/foldable safe insets.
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
