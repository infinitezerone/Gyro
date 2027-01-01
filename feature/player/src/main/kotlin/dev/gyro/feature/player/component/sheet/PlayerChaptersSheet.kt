package dev.gyro.feature.player.component.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.PlayerChaptersPanelUiState
import dev.gyro.feature.player.component.sheet.common.SheetToolHeader
import dev.gyro.feature.player.component.sheet.panels.ChaptersPanelContent

/** Standalone chapter list sheet (PlayerChaptersSheet), fully decoupled from the playlist. */
@Composable
fun PlayerChaptersSheet(
    state: PlayerChaptersPanelUiState,
    callbacks: PlayerSheetCallbacks,
    isLandscape: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onBindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onUnbindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onSheetMotionActiveChanged: (Boolean) -> Unit = {},
    onHidden: () -> Unit = {},
) {
    AnchoredSheetScaffold(
        visible = visible,
        isLandscape = isLandscape,
        heightFraction = 0.60f,
        onBindSheetMetricsProvider = onBindSheetMetricsProvider,
        onUnbindSheetMetricsProvider = onUnbindSheetMetricsProvider,
        onSheetMotionActiveChanged = onSheetMotionActiveChanged,
        onDismiss = onDismiss,
        onHidden = onHidden,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(),
        ) {
            val titleText = if (state.chapters.isNotEmpty()) {
                "${stringResource(R.string.sheet_tab_chapters)} (${state.chapters.size})"
            } else {
                stringResource(R.string.sheet_tab_chapters)
            }
            SheetToolHeader(title = titleText)

            Spacer(modifier = Modifier.height(4.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                ChaptersPanelContent(state, callbacks)
            }
        }
    }
}
