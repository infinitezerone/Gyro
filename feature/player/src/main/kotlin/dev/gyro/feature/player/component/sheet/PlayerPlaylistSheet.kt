package dev.gyro.feature.player.component.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.PlayerPlaylistPanelUiState
import dev.gyro.feature.player.component.sheet.common.SheetToolHeader
import dev.gyro.feature.player.component.sheet.panels.PlaylistPanelContent

/**
 * Standalone playlist and episode sheet (PlayerPlaylistSheet).
 * Focuses on episode picking, queue reordering and removal; the chapter list has been split out into [PlayerChaptersSheet].
 */
@Composable
fun PlayerPlaylistSheet(
    state: PlayerPlaylistPanelUiState,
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
        heightFraction = 0.65f,
        onBindSheetMetricsProvider = onBindSheetMetricsProvider,
        onUnbindSheetMetricsProvider = onUnbindSheetMetricsProvider,
        onSheetMotionActiveChanged = onSheetMotionActiveChanged,
        onDismiss = onDismiss,
        onHidden = onHidden,
        modifier = modifier,
    ) {
        var isEditingQueue by remember { mutableStateOf(false) }
        LaunchedEffect(state.playlist.size) {
            if (state.playlist.size <= 1) {
                isEditingQueue = false
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth(),
        ) {
            val playlistTitle = if (state.playlist.isNotEmpty()) {
                "${stringResource(R.string.sheet_tab_playlist)} (${state.playlist.size})"
            } else {
                stringResource(R.string.sheet_tab_playlist)
            }
            SheetToolHeader(
                title = playlistTitle,
                actionLabel = if (state.playlist.size > 1) {
                    stringResource(if (isEditingQueue) R.string.playlist_edit_done else R.string.playlist_edit)
                } else {
                    null
                },
                onActionClick = if (state.playlist.size > 1) {
                    { isEditingQueue = !isEditingQueue }
                } else {
                    null
                },
            )

            Spacer(modifier = Modifier.height(4.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                PlaylistPanelContent(state, callbacks, isEditing = isEditingQueue)
            }
        }
    }
}
