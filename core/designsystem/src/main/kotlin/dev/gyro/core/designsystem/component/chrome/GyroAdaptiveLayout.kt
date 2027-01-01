package dev.gyro.core.designsystem.component.chrome
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Window width breakpoint categories (aligned with the common Material 3 WindowSizeClass thresholds). */
enum class GyroWindowWidthClass {
    Compact,
    Medium,
    Expanded,
}

/** Responsive size snapshot of the current window, used to adapt layouts for phone landscape and foldables/tablets. */
@Immutable
data class GyroWindowMetrics(
    val widthDp: Dp,
    val heightDp: Dp,
    val widthClass: GyroWindowWidthClass,
    val isCompactHeight: Boolean,
) {
    /** Large-screen window with min side >= 600dp (unfolded foldables, tablets, desktop windows); Android 16+ ignores forced orientation there. */
    val isLargeScreen: Boolean
        get() = minOf(widthDp, heightDp) >= 600.dp
}

/** Pure function computing responsive breakpoints from window width/height (dp) so unit tests can cover it. */
fun classifyGyroWindowMetrics(
    widthDp: Dp,
    heightDp: Dp,
): GyroWindowMetrics {
    val widthClass = when {
        widthDp >= 840.dp -> GyroWindowWidthClass.Expanded
        widthDp >= 600.dp -> GyroWindowWidthClass.Medium
        else -> GyroWindowWidthClass.Compact
    }
    return GyroWindowMetrics(
        widthDp = widthDp,
        heightDp = heightDp,
        widthClass = widthClass,
        isCompactHeight = heightDp < 480.dp,
    )
}

/** Reads the current window size and returns [GyroWindowMetrics]. */
@Composable
fun rememberGyroWindowMetrics(): GyroWindowMetrics {
    val containerSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val widthDp = with(density) { containerSize.width.toDp() }
    val heightDp = with(density) { containerSize.height.toDp() }
    return classifyGyroWindowMetrics(widthDp = widthDp, heightDp = heightDp)
}

/** Default maximum readable content width per page type on large screens and in landscape. */
object GyroAdaptiveWidthDefaults {
    val SettingsFormMaxWidth: Dp = 720.dp
    val MediaListMaxWidth: Dp = 840.dp
    val FolderGridMaxWidth: Dp = 880.dp
    val VideoGridMaxWidth: Dp = 1080.dp
    val BottomSheetMaxWidth: Dp = 560.dp
}
