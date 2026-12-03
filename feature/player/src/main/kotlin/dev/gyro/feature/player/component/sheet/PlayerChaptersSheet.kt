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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.component.sheet.panels.ChaptersPanelContent

/**
 * 独立章节列表抽屉 (PlayerChaptersSheet)，完全与播放列表解耦。
 */
@Composable
fun PlayerChaptersSheet(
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
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        ) {
            val titleText = if (state.chapters.isNotEmpty()) {
                "${stringResource(R.string.sheet_tab_chapters)} (${state.chapters.size})"
            } else {
                stringResource(R.string.sheet_tab_chapters)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = titleText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.TextPrimary,
                )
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

            Spacer(modifier = Modifier.height(4.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                ChaptersPanelContent(state, callbacks)
            }
        }
    }
}
