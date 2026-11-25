package dev.gyro.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors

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

    /** 沉浸模式下滚动内容首项建议避让的顶部距离。 */
    val ContentTopClearance: Dp = 56.dp

    /** 给滚动内容留出的底部避让，避免最后一项被悬浮底栏遮住。 */
    val ContentBottomClearance: Dp = 108.dp
}

/**
 * 页面级悬浮框架（参考 MiniBgm [BgmFloatingPageScaffold] 规范）。
 *
 * 采用“内容全幅铺满、chrome 悬浮在内容之上”的沉浸式结构：
 * - [content] 铺满整页并绘制在顶/底栏之下，滚动内容可自然穿行到状态栏与导航栏后方；
 * - [topBarMode] 为 [GyroTopBarMode.Immersive] 时自动叠加 [GyroTopChromeScrim] 顶部渐隐天幕；
 * - [floatingBottomBar] 独立悬浮在内容层上方，并自动附带 [GyroFloatingChromeScrim] 与导航栏安全区呼吸距离。
 */
@Composable
fun GyroFloatingPageScaffold(
    modifier: Modifier = Modifier,
    topBarMode: GyroTopBarMode = GyroTopBarMode.Immersive,
    topScrimHeight: Dp? = null,
    topScrimSolidHeight: Dp? = null,
    topBar: @Composable () -> Unit = {},
    floatingBottomBar: (@Composable () -> Unit)? = null,
    floatingBottomBarSink: Dp = GyroFloatingPageScaffoldDefaults.FloatingChromeSink,
    floatingActionButton: (@Composable () -> Unit)? = null,
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background),
    ) {
        content()

        if (topBarMode == GyroTopBarMode.Immersive) {
            GyroTopChromeScrim(
                modifier = Modifier.align(Alignment.TopCenter),
                height = topScrimHeight,
                solidHeight = topScrimSolidHeight,
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
        ) {
            topBar()
        }

        if (floatingBottomBar != null) {
            GyroFloatingChromeScrim(modifier = Modifier.align(Alignment.BottomCenter))
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = floatingBottomBarSink),
            ) {
                floatingBottomBar()
            }
        }

        if (floatingActionButton != null) {
            val fabBottom = if (floatingBottomBar != null) floatingBottomBarSink else 16.dp
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = fabBottom),
            ) {
                floatingActionButton()
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth(),
        ) {
            snackbarHost()
        }
    }
}
