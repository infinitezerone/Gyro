package dev.gyro.feature.player.component.sheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroPillButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.component.sheet.panels.PlaylistPanelContent

/**
 * 独立的播放列表与选集抽屉 (PlayerPlaylistSheet)。
 * 专注选集、队列排序与删减，章节列表已彻底拆出为独立的 [PlayerChaptersSheet]。
 */
@Composable
fun PlayerPlaylistSheet(
    state: PlayerSheetUiState,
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
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        ) {
            val playlistTitle = if (state.playlist.isNotEmpty()) {
                "${stringResource(R.string.sheet_tab_playlist)} (${state.playlist.size})"
            } else {
                stringResource(R.string.sheet_tab_playlist)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = playlistTitle,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.TextPrimary,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.playlist.size > 1) {
                        GyroPillButton(
                            text = stringResource(
                                if (isEditingQueue) R.string.playlist_edit_done else R.string.playlist_edit,
                            ),
                            onClick = { isEditingQueue = !isEditingQueue },
                            containerColor = if (isEditingQueue) {
                                GyroColors.Primary.copy(alpha = 0.22f)
                            } else {
                                GyroColors.PanelCardElevated
                            },
                            contentColor = if (isEditingQueue) {
                                GyroColors.Primary
                            } else {
                                GyroColors.TextPrimary
                            },
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Close,
                            contentDescription = stringResource(R.string.action_cancel),
                            tint = GyroColors.TextSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                PlaylistPanelContent(state, callbacks, isEditing = isEditingQueue)
            }
        }
    }
}
