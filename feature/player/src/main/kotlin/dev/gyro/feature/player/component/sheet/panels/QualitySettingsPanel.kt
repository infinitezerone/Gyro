package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.feature.player.PlayerQualitySettingsPanelUiState
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.common.EmptyTrackNotice
import dev.gyro.feature.player.component.sheet.common.sortEditionsForDisplay

/**
 * 画质 / 多版本选择子面板（供底栏清晰度按钮直达或从抽屉首页进入）。
 */
@Composable
internal fun QualitySettingsPanelContent(
    state: PlayerQualitySettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
    onDismiss: () -> Unit,
) {
    val displayEditions = remember(state.editions) {
        sortEditionsForDisplay(state.editions)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
    ) {
        GyroSettingsGroup {
            if (displayEditions.isEmpty()) {
                EmptyTrackNotice(stringResource(R.string.player_quality_empty))
            } else {
                displayEditions.forEachIndexed { index, item ->
                    if (index > 0) GyroGroupDivider()
                    GyroRadioRow(
                        title = item.primaryLabel,
                        subtitle = item.subtitle,
                        selected = item.edition.isSelected,
                        onClick = {
                            callbacks.onSelectEdition(item.edition.id)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}
