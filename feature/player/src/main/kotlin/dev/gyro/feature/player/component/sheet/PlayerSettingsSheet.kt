package dev.gyro.feature.player.component.sheet

import androidx.compose.runtime.Composable
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.PlayerSheetPanelStates

private const val PORTRAIT_SHEET_HEIGHT_FRACTION = 0.62f
private const val ONLINE_SUBTITLE_SHEET_HEIGHT_FRACTION = 0.78f

/** Height cap of the portrait settings sheet. The danmaku panel scrolls like normal settings pages; only the online subtitle list uses 78%. */
internal fun portraitSheetHeightFraction(route: PlayerSheetRoute): Float =
    if (route == PlayerSheetRoute.ONLINE_SUBTITLES) {
        ONLINE_SUBTITLE_SHEET_HEIGHT_FRACTION
    } else {
        PORTRAIT_SHEET_HEIGHT_FRACTION
    }

/**
 * Player settings sheet host (PlayerSettingsSheet).
 * Landscape uses a right side sheet, portrait a bottom sheet; the drag/animation shell is handled by [AnchoredSheetScaffold].
 * Inner page back stack is held by [SheetNavState], and back handling lives in [dev.gyro.feature.player.PlayerSheetsHost].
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
            onSelectTab = nav::push,
            onDismiss = onDismiss,
        )
    }
}
