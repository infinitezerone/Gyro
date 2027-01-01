package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.SettingScope
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerSpeedSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.displayLabel
import kotlin.math.abs

/** Playback speed fine-tune subpanel (reached from the bottom bar `1.0x` or the sheet home). */
@Composable
internal fun SpeedSettingsPanelContent(
    state: PlayerSpeedSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val isModified = abs(state.currentSpeed - state.speedBaseline) >= 0.01f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
    ) {
        SheetSectionHeader(
            title = stringResource(R.string.settings_playback_speed),
            scopeLabel = SettingScope.SESSION.displayLabel(),
        )
        GyroSettingsGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlaybackSpeed.rows.forEach { rowValues ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        rowValues.forEach { sp ->
                            GyroChip(
                                label = "${PlaybackSpeed.format(sp)}x",
                                selected = abs(state.currentSpeed - sp) < 0.02f,
                                onClick = { callbacks.onSelectSpeed(sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            GyroGroupDivider()

            GyroFineTuneSliderRow(
                label = stringResource(R.string.custom_speed_slider),
                valueText = "${PlaybackSpeed.format(state.currentSpeed)}x",
                value = state.currentSpeed,
                valueRange = PlaybackSpeed.MIN..PlaybackSpeed.MAX,
                step = PlaybackSpeed.STEP,
                snapValue = state.speedBaseline,
                snapThreshold = 0.06f,
                isModified = isModified,
                onValueChange = { raw ->
                    callbacks.onSelectSpeed(PlaybackSpeed.snap(raw))
                },
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )
        }
    }
}
