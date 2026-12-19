package dev.gyro.feature.player.component.sheet

import androidx.compose.runtime.Composable
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.PlayerSheetPanelStates

private const val PORTRAIT_SHEET_HEIGHT_FRACTION = 0.62f
private const val ONLINE_SUBTITLE_SHEET_HEIGHT_FRACTION = 0.78f

/** 竖屏设置抽屉的高度上限。弹幕面板可滚动，与普通设置页一致；只有在线字幕列表使用 78%。 */
internal fun portraitSheetHeightFraction(route: PlayerSheetRoute): Float =
    if (route == PlayerSheetRoute.ONLINE_SUBTITLES) {
        ONLINE_SUBTITLE_SHEET_HEIGHT_FRACTION
    } else {
        PORTRAIT_SHEET_HEIGHT_FRACTION
    }

/**
 * 播放器设置抽屉宿主 (PlayerSettingsSheet)。
 * 横屏为右侧抽屉，竖屏为底部抽屉；拖拽/动画外壳统一由 [AnchoredSheetScaffold] 承担。
 * 内部页的返回栈由 [SheetNavState] 持有，返回键处理统一在 [dev.gyro.feature.player.PlayerSheetsHost]。
 */
@Composable
fun PlayerSettingsSheet(
    panelStates: PlayerSheetPanelStates,
    callbacks: PlayerSheetCallbacks,
    statsOverlayEnabled: Boolean,
    nav: SheetNavState,
    visible: Boolean = true,
    isLandscape: Boolean = false,
    onBindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onUnbindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onSheetMotionActiveChanged: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
    onHidden: () -> Unit = {},
) {
    val sheetHeightFraction = portraitSheetHeightFraction(nav.current)
    AnchoredSheetScaffold(
        visible = visible,
        isLandscape = isLandscape,
        heightFraction = sheetHeightFraction,
        onBindSheetMetricsProvider = onBindSheetMetricsProvider,
        onUnbindSheetMetricsProvider = onUnbindSheetMetricsProvider,
        onSheetMotionActiveChanged = onSheetMotionActiveChanged,
        onDismiss = onDismiss,
        onHidden = onHidden,
    ) {
        PlayerSettingsSheetContent(
            panelStates = panelStates,
            callbacks = callbacks,
            statsOverlayEnabled = statsOverlayEnabled,
            selectedTab = nav.current,
            backStackDepth = nav.depth,
            canNavigateBack = nav.canGoBack,
            onSelectTab = nav::push,
            onNavigateBack = { if (!nav.goBack()) onDismiss() },
            onDismiss = onDismiss,
        )
    }
}
