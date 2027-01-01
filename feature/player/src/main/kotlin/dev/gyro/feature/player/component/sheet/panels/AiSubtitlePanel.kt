package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroInfoRow
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.formatTargetLanguageLabel
import dev.gyro.core.model.isSameLanguageFamily
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.feature.player.PlayerSubtitleSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing

/**
 * 'AI subtitle' subpage: centralizes text subtitle translation and live audio-track recognition when no subtitles exist,
 * avoiding piling low-frequency AI controls into the main subtitle panel and online search panel.
 */
@Composable
internal fun AiSubtitlePanelContent(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    var showAiAppearanceSheet by remember { mutableStateOf(false) }
    val primaryTrack = state.subtitleTracks.firstOrNull { it.isSelected }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(title = stringResource(R.string.ai_subtitle_section_translate))
            GyroSettingsGroup {
                when {
                    primaryTrack == null -> {
                        GyroInfoRow(
                            title = stringResource(R.string.ai_subtitle_translate_no_track),
                            value = "",
                            icon = GyroIcons.Info,
                        )
                    }
                    primaryTrack.subtitleKind == SubtitleTrackKind.BITMAP -> {
                        GyroInfoRow(
                            title = stringResource(R.string.ai_subtitle_translate_bitmap_unsupported),
                            value = "",
                            icon = GyroIcons.Info,
                        )
                    }
                    else -> {
                        TextTrackTranslationSection(
                            primaryTrack = primaryTrack,
                            state = state,
                            callbacks = callbacks,
                        )
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(title = stringResource(R.string.ai_subtitle_section_live_asr))
            GyroSettingsGroup {
                if (!state.aiSubtitleConfigured) {
                    GyroNavigationRow(
                        title = stringResource(R.string.ai_subtitle_toggle_title),
                        subtitle = stringResource(R.string.ai_subtitle_toggle_summary_unconfigured),
                        value = stringResource(R.string.ai_subtitle_action_setup_now),
                        icon = GyroIcons.AutoAwesome,
                        onClick = callbacks.onOpenAiSubtitleSettings,
                    )
                } else {
                    GyroSwitchRow(
                        title = stringResource(R.string.ai_subtitle_toggle_title),
                        subtitle = stringResource(R.string.ai_subtitle_toggle_summary_ready),
                        icon = GyroIcons.AutoAwesome,
                        checked = state.aiSubtitleEnabled,
                        onCheckedChange = callbacks.onToggleAiSubtitle,
                    )

                    if (state.aiSubtitleEnabled) {
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.ai_subtitle_overlay_visible_title),
                            subtitle = stringResource(R.string.ai_subtitle_overlay_visible_summary),
                            checked = state.aiSubtitleOverlayVisible,
                            onCheckedChange = callbacks.onSetAiSubtitleOverlayVisible,
                        )
                        if (state.aiSubtitleTranslationEnabled) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroSwitchRow(
                                title = stringResource(R.string.ai_subtitle_bilingual_title),
                                checked = state.aiSubtitleShowBilingual,
                                onCheckedChange = callbacks.onSetAiSubtitleShowBilingual,
                            )
                        }
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.ai_subtitle_appearance_title),
                            value = if (state.aiSubtitleFollowSubtitleStyle) {
                                stringResource(R.string.ai_subtitle_appearance_follow)
                            } else {
                                stringResource(R.string.ai_subtitle_appearance_custom)
                            },
                            onClick = { showAiAppearanceSheet = true },
                        )
                    }

                    val aiState = state.aiSubtitleState
                    if (state.aiSubtitleEnabled || aiState !is AiSubtitleSessionState.Idle) {
                        when (aiState) {
                            is AiSubtitleSessionState.Running -> {
                                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                GyroInfoRow(
                                    title = stringResource(
                                        R.string.ai_subtitle_status_running,
                                        formatDuration(aiState.bufferedUntilMs),
                                        aiState.processedCuesCount,
                                    ),
                                    value = "",
                                    icon = GyroIcons.Info,
                                )
                                if (aiState.processedCuesCount > 0) {
                                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                    GyroActionRow(
                                        title = stringResource(R.string.ai_subtitle_export_srt),
                                        icon = GyroIcons.Save,
                                        onClick = callbacks.onExportAiSubtitles,
                                    )
                                }
                            }
                            is AiSubtitleSessionState.Error -> {
                                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                GyroInfoRow(
                                    title = stringResource(R.string.ai_subtitle_status_error, aiState.reason),
                                    value = "",
                                    icon = GyroIcons.Info,
                                )
                            }
                            AiSubtitleSessionState.Idle -> Unit
                        }
                    }
                }
            }
        }

        GyroSettingsGroup {
            GyroNavigationRow(
                title = stringResource(R.string.ai_subtitle_open_settings),
                icon = GyroIcons.Settings,
                onClick = callbacks.onOpenAiSubtitleSettings,
            )
        }
    }

    if (showAiAppearanceSheet) {
        AiSubtitleAppearanceSheet(
            state = state,
            callbacks = callbacks,
            onDismiss = { showAiAppearanceSheet = false },
        )
    }
}

@Composable
private fun TextTrackTranslationSection(
    primaryTrack: TrackInfo,
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    when (val trState = state.textTranslationState) {
        is TextSubtitleTranslationState.Extracting -> {
            CompactTranslationProgressBlock(
                label = stringResource(R.string.ai_subtitle_translate_extracting, trState.trackTitle),
                progress = null,
                onCancel = callbacks.onCancelTextSubtitleTranslation,
            )
        }
        is TextSubtitleTranslationState.Translating -> {
            val progress = (trState.completedCues.toFloat() / trState.totalCues.coerceAtLeast(1)).coerceIn(0f, 1f)
            CompactTranslationProgressBlock(
                label = stringResource(
                    R.string.ai_subtitle_translate_progress,
                    trState.completedCues,
                    trState.totalCues,
                    trState.targetLanguage,
                ),
                progress = progress,
                onCancel = callbacks.onCancelTextSubtitleTranslation,
            )
        }
        is TextSubtitleTranslationState.Failed -> {
            Text(
                text = stringResource(R.string.ai_subtitle_translate_failed, trState.reason),
                color = GyroColors.Error,
                style = GyroTypography.Subtitle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            TextTrackTranslateIdleRow(primaryTrack = primaryTrack, state = state, callbacks = callbacks)
        }
        TextSubtitleTranslationState.Idle -> {
            TextTrackTranslateIdleRow(primaryTrack = primaryTrack, state = state, callbacks = callbacks)
        }
    }
}

@Composable
private fun CompactTranslationProgressBlock(
    label: String,
    progress: Float?,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = GyroColors.TextPrimary,
                style = GyroTypography.Body,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onCancel,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    text = stringResource(R.string.ai_subtitle_translate_cancel),
                    color = GyroColors.PrimaryLight,
                )
            }
        }
        if (progress == null) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = GyroColors.Primary,
                trackColor = GyroColors.PanelTrack,
            )
        } else {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = GyroColors.Primary,
                trackColor = GyroColors.PanelTrack,
            )
        }
    }
}

@Composable
private fun TextTrackTranslateIdleRow(
    primaryTrack: TrackInfo,
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    if (!state.aiTextTranslationConfigured) {
        GyroNavigationRow(
            title = stringResource(R.string.ai_subtitle_translate_track_unconfigured_title),
            subtitle = stringResource(R.string.ai_subtitle_translate_track_unconfigured_summary),
            value = stringResource(R.string.ai_subtitle_action_setup_now),
            icon = GyroIcons.AutoAwesome,
            onClick = callbacks.onOpenAiSubtitleSettings,
        )
    } else {
        val targetLabel = formatTargetLanguageLabel(state.aiTargetLanguage)
        val sameLanguage = isSameLanguageFamily(primaryTrack.lang, state.aiTargetLanguage)
        val subtitleText = when {
            sameLanguage -> stringResource(R.string.ai_subtitle_translate_same_language_hint)
            state.aiTranslationUsesLocalModel -> stringResource(R.string.ai_subtitle_translate_local_slow_hint)
            state.aiSubtitleShowBilingual -> stringResource(R.string.ai_subtitle_translate_track_bilingual)
            else -> stringResource(R.string.ai_subtitle_translate_track_monolingual)
        }
        GyroActionRow(
            title = stringResource(R.string.ai_subtitle_translate_track_title, targetLabel),
            subtitle = subtitleText,
            icon = GyroIcons.AutoAwesome,
            onClick = callbacks.onTranslateCurrentSubtitleTrack,
        )
    }
}
