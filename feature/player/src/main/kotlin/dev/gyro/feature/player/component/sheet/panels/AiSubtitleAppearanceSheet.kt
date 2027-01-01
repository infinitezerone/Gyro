package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.ui.component.settings.SubtitleStyleForm
import dev.gyro.feature.player.PlayerSubtitleSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks

/**
 * AI subtitle 'appearance' panel: avoidance, free dragging, independent style overrides.
 * Position is stored only in AI subtitle settings and never touches native subtitle tracks or global mpv styles.
 */
@Composable
internal fun AiSubtitleAppearanceSheet(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
    onDismiss: () -> Unit,
) {
    GyroBottomSheet(
        title = stringResource(R.string.ai_subtitle_appearance_title),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GyroSettingsGroup {
                GyroSwitchRow(
                    title = stringResource(R.string.ai_subtitle_avoid_native_title),
                    subtitle = if (state.aiSubtitleFreeDrag) {
                        stringResource(R.string.ai_subtitle_free_drag_ignores_avoid)
                    } else {
                        stringResource(R.string.ai_subtitle_avoid_native_summary)
                    },
                    checked = state.aiSubtitleAvoidNativeSubtitle,
                    enabled = !state.aiSubtitleFreeDrag,
                    onCheckedChange = { checked ->
                        callbacks.onUpdateAiSubtitleOverlay { it.copy(avoidNativeSubtitle = checked) }
                    },
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.ai_subtitle_free_drag_title),
                    subtitle = stringResource(R.string.ai_subtitle_free_drag_summary),
                    checked = state.aiSubtitleFreeDrag,
                    onCheckedChange = { checked ->
                        callbacks.onUpdateAiSubtitleOverlay {
                            it.copy(
                                freeDrag = checked,
                                anchorFraction = if (checked) it.anchorFraction else null,
                            )
                        }
                    },
                )
                if (state.aiSubtitleHasAnchor) {
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroActionRow(
                        title = stringResource(R.string.ai_subtitle_reset_position),
                        icon = GyroIcons.RestartAlt,
                        onClick = {
                            callbacks.onUpdateAiSubtitleOverlay { it.copy(anchorFraction = null) }
                        },
                    )
                }
            }

            GyroSettingsGroup {
                GyroSwitchRow(
                    title = stringResource(R.string.ai_subtitle_custom_style_title),
                    subtitle = stringResource(R.string.ai_subtitle_custom_style_summary),
                    checked = !state.aiSubtitleFollowSubtitleStyle,
                    onCheckedChange = { custom ->
                        callbacks.onUpdateAiSubtitleOverlay { it.copy(followSubtitleStyle = !custom) }
                    },
                )
            }

            if (!state.aiSubtitleFollowSubtitleStyle) {
                GyroSettingsGroup {
                    SubtitleStyleForm(
                        scaleApplies = true,
                        styleApplies = true,
                        styleHint = null,
                        overrideMode = SubAssOverrideMode.RESPECT,
                        onSetOverrideMode = {},
                        onApplyPreset = { preset ->
                            callbacks.onUpdateAiSubtitleOverlay {
                                it.copy(
                                    scale = preset.scale,
                                    textColor = preset.colorHex,
                                    backColor = preset.backColorHex,
                                    borderSize = preset.borderSize,
                                )
                            }
                        },
                        scale = state.aiSubtitleScale,
                        onSetScale = { value ->
                            callbacks.onUpdateAiSubtitleOverlay { it.copy(scale = value) }
                        },
                        pos = 100L,
                        onSetPos = {},
                        colorHex = state.aiSubtitleColor,
                        onSetColor = { hex ->
                            callbacks.onUpdateAiSubtitleOverlay { it.copy(textColor = hex) }
                        },
                        borderSize = state.aiSubtitleBorderSize,
                        onSetBorderSize = { value ->
                            callbacks.onUpdateAiSubtitleOverlay { it.copy(borderSize = value) }
                        },
                        backColorHex = state.aiSubtitleBackColor,
                        onSetBackColor = { hex ->
                            callbacks.onUpdateAiSubtitleOverlay { it.copy(backColor = hex) }
                        },
                        showOverrideSelector = false,
                        showAppearanceDetails = true,
                        showPositionSlider = false,
                    )
                }
            }
        }
    }
}
