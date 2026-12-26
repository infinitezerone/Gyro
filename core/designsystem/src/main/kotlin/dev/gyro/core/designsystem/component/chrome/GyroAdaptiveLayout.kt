package dev.gyro.core.designsystem.component.chrome
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 窗口宽度断点分类（对齐 Material 3 WindowSizeClass 常用阈值）。
 */
enum class GyroWindowWidthClass {
    Compact,
    Medium,
    Expanded,
}

/**
 * 当前窗口的响应式尺寸快照，用于手机横屏与折叠屏/平板布局适配。
 */
@Immutable
data class GyroWindowMetrics(
    val widthDp: Dp,
    val heightDp: Dp,
    val widthClass: GyroWindowWidthClass,
    val isCompactHeight: Boolean,
) {
    /** 最小边 >= 600dp 的大屏窗口（展开态折叠屏、平板、桌面窗口），Android 16+ 会忽略强转方向。 */
    val isLargeScreen: Boolean
        get() = minOf(widthDp, heightDp) >= 600.dp
}

/**
 * 根据窗口宽高（dp）计算响应式断点的纯函数，便于单元测试覆盖。
 */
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

/**
 * 读取当前窗口尺寸并返回 [GyroWindowMetrics]。
 */
@Composable
fun rememberGyroWindowMetrics(): GyroWindowMetrics {
    val containerSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val widthDp = with(density) { containerSize.width.toDp() }
    val heightDp = with(density) { containerSize.height.toDp() }
    return classifyGyroWindowMetrics(widthDp = widthDp, heightDp = heightDp)
}

/**
 * 大屏与横屏场景下各页面类型的内容最大可读宽度默认值。
 */
object GyroAdaptiveWidthDefaults {
    val SettingsFormMaxWidth: Dp = 720.dp
    val MediaListMaxWidth: Dp = 840.dp
    val FolderGridMaxWidth: Dp = 880.dp
    val VideoGridMaxWidth: Dp = 1080.dp
    val BottomSheetMaxWidth: Dp = 560.dp
}
