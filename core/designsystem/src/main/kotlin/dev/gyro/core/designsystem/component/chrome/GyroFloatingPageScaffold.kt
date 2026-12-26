package dev.gyro.core.designsystem.component.chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.component.control.clearFocusOnTap

enum class GyroTopBarMode {
    Immersive,
    Solid,
}

/**
 * 页面级悬浮框架默认尺寸常量（参考 MiniBgm 规范）。
 */
object GyroFloatingPageScaffoldDefaults {
    /** 标准悬浮顶栏高度。 */
    val TopBarHeight: Dp = 56.dp

    /** 悬浮底栏距离导航栏安全区的下沉呼吸距离。 */
    val FloatingChromeSink: Dp = 24.dp

    /** 紧凑高度（手机横屏）下悬浮底栏的下沉呼吸距离。 */
    val FloatingChromeSinkCompactHeight: Dp = 12.dp

    /** 顶部渐隐天幕在顶栏下方延伸的衰减尾段高度。 */
    val TopScrimFadeTail: Dp = 16.dp

    /** 沉浸模式下滚动内容首项固定避让的最小顶部距离（覆盖顶栏与渐隐尾段安全边距）。 */
    val ContentTopClearance: Dp = TopBarHeight + TopScrimFadeTail

    /** 存在悬浮底栏时，给滚动内容留出的底部避让。 */
    val ContentBottomClearance: Dp = 108.dp

    /** 紧凑高度（手机横屏）且存在悬浮底栏时，给滚动内容留出的底部避让。 */
    val ContentBottomClearanceCompactHeight: Dp = 92.dp

    /** 无悬浮底栏时，给滚动内容留出的底部避让。 */
    val ContentBottomClearanceNoBar: Dp = 24.dp

}

/**
 * 页面级悬浮框架（参考 MiniBgm [BgmFloatingPageScaffold] 规范）。
 *
 * 采用“内容全幅铺满、chrome 悬浮在内容之上”的沉浸式结构：
 * - [content] 铺满整页并绘制在顶/底栏之下，通过回调参数接收统一计算好的 [PaddingValues]（已包含状态栏、顶栏最小安全距离、导航栏与可选悬浮底栏避让），滚动内容可自然穿行到顶栏渐隐天幕后方；
 * - [topBarMode] 为 [GyroTopBarMode.Immersive] 时自动叠加 [GyroTopChromeScrim] 顶部渐隐天幕；
 * - [floatingBottomBar] 独立悬浮在内容层上方，并自动附带 [GyroFloatingChromeScrim] 与导航栏安全区呼吸距离。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroFloatingPageScaffold(
    modifier: Modifier = Modifier,
    topBarMode: GyroTopBarMode = GyroTopBarMode.Immersive,
    topScrimHeight: Dp? = null,
    topScrimSolidHeight: Dp? = null,
    topScrimAlpha: Float = 1f,
    topScrimAlphaProvider: (() -> Float)? = null,
    contentMaxWidth: Dp = Dp.Unspecified,
    topBar: @Composable () -> Unit = {},
    floatingBottomBar: (@Composable () -> Unit)? = null,
    floatingBottomBarSink: Dp = GyroFloatingPageScaffoldDefaults.FloatingChromeSink,
    floatingActionButton: (@Composable () -> Unit)? = null,
    reserveFloatingBottomBarSpace: Boolean = false,
    applyImePadding: Boolean = true,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val windowMetrics = rememberGyroWindowMetrics()
    val layoutDirection = LocalLayoutDirection.current
    val safeHorizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val safeHorizontalPadding = safeHorizontalInsets.asPaddingValues()
    val safeStart = safeHorizontalPadding.calculateStartPadding(layoutDirection)
    val safeEnd = safeHorizontalPadding.calculateEndPadding(layoutDirection)
    val effectiveBottomBarSink = if (windowMetrics.isCompactHeight) {
        minOf(floatingBottomBarSink, GyroFloatingPageScaffoldDefaults.FloatingChromeSinkCompactHeight)
    } else {
        floatingBottomBarSink
    }
    val hasBottomBarSpace = floatingBottomBar != null || reserveFloatingBottomBarSpace
    val bottomClearance = when {
        !hasBottomBarSpace -> GyroFloatingPageScaffoldDefaults.ContentBottomClearanceNoBar
        windowMetrics.isCompactHeight -> GyroFloatingPageScaffoldDefaults.ContentBottomClearanceCompactHeight
        else -> GyroFloatingPageScaffoldDefaults.ContentBottomClearance
    }

    val statusBarTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val imeBottom = if (!hasBottomBarSpace && applyImePadding) {
        WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    } else {
        0.dp
    }
    val effectiveBottomInset = (navBarBottom - imeBottom).coerceAtLeast(0.dp)

    val density = LocalDensity.current
    var measuredWidthDp by remember(windowMetrics.widthDp) { mutableStateOf(windowMetrics.widthDp) }
    val extraHorizontal = computeCenteredExtraHorizontal(
        containerWidthDp = measuredWidthDp,
        safeStart = safeStart,
        safeEnd = safeEnd,
        contentMaxWidth = contentMaxWidth,
    )
    val contentPadding = PaddingValues(
        start = safeStart + extraHorizontal,
        top = statusBarTop + GyroFloatingPageScaffoldDefaults.ContentTopClearance,
        end = safeEnd + extraHorizontal,
        bottom = effectiveBottomInset + bottomClearance,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background)
            .clearFocusOnTap()
            .then(
                if (contentMaxWidth != Dp.Unspecified) {
                    Modifier.onSizeChanged { size ->
                        val widthDp = with(density) { size.width.toDp() }
                        if (widthDp != measuredWidthDp) {
                            measuredWidthDp = widthDp
                        }
                    }
                } else {
                    Modifier
                }
            ),
    ) {
        if (!hasBottomBarSpace && applyImePadding) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
            ) {
                content(contentPadding)
            }
        } else {
            content(contentPadding)
        }

        if (topBarMode == GyroTopBarMode.Immersive) {
            GyroTopChromeScrim(
                modifier = Modifier.align(Alignment.TopCenter),
                height = topScrimHeight,
                solidHeight = topScrimSolidHeight,
                scrimAlpha = topScrimAlpha,
                scrimAlphaProvider = topScrimAlphaProvider,
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(safeHorizontalInsets),
        ) {
            topBar()
        }

        when {
            floatingBottomBar != null && floatingActionButton != null -> {
                GyroFloatingChromeScrim(modifier = Modifier.align(Alignment.BottomCenter))
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(safeHorizontalInsets)
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = effectiveBottomBarSink),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    floatingBottomBar()
                    floatingActionButton()
                }
            }
            floatingBottomBar != null -> {
                GyroFloatingChromeScrim(modifier = Modifier.align(Alignment.BottomCenter))
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(safeHorizontalInsets)
                        .navigationBarsPadding()
                        .padding(bottom = effectiveBottomBarSink),
                ) {
                    floatingBottomBar()
                }
            }
            floatingActionButton != null -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(safeHorizontalInsets)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = 16.dp),
                ) {
                    floatingActionButton()
                }
            }
        }

    }
}

internal fun computeCenteredExtraHorizontal(
    containerWidthDp: Dp,
    safeStart: Dp,
    safeEnd: Dp,
    contentMaxWidth: Dp,
): Dp {
    if (contentMaxWidth == Dp.Unspecified) return 0.dp
    val safeWidthDp = (containerWidthDp - safeStart - safeEnd).coerceAtLeast(0.dp)
    return if (safeWidthDp > contentMaxWidth) (safeWidthDp - contentMaxWidth) / 2f else 0.dp
}
