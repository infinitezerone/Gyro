package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.ui.component.settings.GyroSubtitleCodepageOptions
import dev.gyro.core.ui.component.overlay.SubtitleFontPickerSheet
import dev.gyro.core.ui.component.settings.SubtitleStyleForm
import dev.gyro.core.ui.component.settings.gyroSubtitleCodepageLabel
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SettingScope
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerSubtitleSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.common.DelayCalibrationBlock
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing
import dev.gyro.feature.player.component.sheet.common.displayLabel
import kotlin.math.abs
import kotlin.math.roundToLong

/** Single scope contract shared by subtitle settings sections, badges, and contract tests. */
internal enum class SubtitleSettingItem(val scope: SettingScope) {
    PRIMARY_SUBTITLE_TRACK(SettingScope.FILE),
    SECONDARY_SUBTITLE_TRACK(SettingScope.FILE),
    SECONDARY_SUBTITLE_DELAY(SettingScope.FILE),
    SUBTITLE_DELAY(SettingScope.FILE),
    SUBTITLE_STYLE(SettingScope.GLOBAL),
    SECONDARY_SUBTITLE_POSITION(SettingScope.GLOBAL),
    SUBTITLE_FONTS_ENCODING(SettingScope.GLOBAL),
}

/**
 * 'Subtitles' domain subpage:
 * Layered progressively as 'pick subtitles -> add subtitles (external / online / AI) -> adjust current subtitle':
 * - primary/secondary subtitles share one card, with the secondary subtitle using a single-line sheet picker to avoid doubling multi-track video lists;
 * - hides useless delay/style/font blocks when no subtitle track is selected; hides font and encoding blocks for bitmap tracks.
 */
@Composable
internal fun SubtitleSettingsPanelContent(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val primaryTrack = state.subtitleTracks.firstOrNull { it.isSelected }
    val secondaryCandidates = primaryTrack
        ?.let { primary -> state.subtitleTracks.filter { it.id != primary.id } }
        .orEmpty()
    val activeSubtitleMpvKeys = remember(state.mpvConfOverriddenKeys) {
        state.mpvConfOverriddenKeys
            .map { it.trim().lowercase() }
            .filter { it in MpvConfig.SUBTITLE_UI_KEYS }
            .sorted()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        if (activeSubtitleMpvKeys.isNotEmpty()) {
            GyroMpvConfBanner(
                overriddenKeys = activeSubtitleMpvKeys,
                subtitle = stringResource(R.string.mpv_config_banner_player_hint),
            )
        }

        if (state.subtitleTracks.isNotEmpty()) {
            PrimarySubtitlesSection(
                state = state,
                secondaryCandidates = secondaryCandidates,
                callbacks = callbacks,
            )
        }

        SubtitleAcquireAndAiSection(state = state, callbacks = callbacks)

        if (primaryTrack != null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SheetSectionHeader(
                    title = stringResource(R.string.sync_sub_delay),
                    scopeLabel = SubtitleSettingItem.SUBTITLE_DELAY.scope.displayLabel(),
                    actionLabel = stringResource(R.string.action_reset),
                    onActionClick = { callbacks.onSetSubDelay(state.subDelayBaselineSec) },
                    actionEnabled = abs(state.subDelaySec - state.subDelayBaselineSec) >= 0.05,
                )
                GyroSettingsGroup {
                    DelayCalibrationBlock(
                        label = stringResource(R.string.sync_sub_delay),
                        currentSec = state.subDelaySec,
                        baselineSec = state.subDelayBaselineSec,
                        onValueChange = callbacks.onSetSubDelay,
                        showHeader = false,
                    )
                }
            }

            SubtitleStyleSection(state = state, callbacks = callbacks)

            if (state.selectedSubtitleKind != SubtitleTrackKind.BITMAP) {
                SubtitleFontsEncodingSection(state = state, callbacks = callbacks)
            }
        }
    }
}

@Composable
private fun PrimarySubtitlesSection(
    state: PlayerSubtitleSettingsPanelUiState,
    secondaryCandidates: List<TrackInfo>,
    callbacks: PlayerSheetCallbacks,
) {
    var showSecondaryPicker by remember { mutableStateOf(false) }
    var showExportFormatPicker by remember { mutableStateOf(false) }
    val primaryTrack = state.subtitleTracks.firstOrNull { it.isSelected }
    val canExportEmbedded = state.isLocalMedia &&
        primaryTrack != null &&
        !primaryTrack.isExternal &&
        primaryTrack.subtitleKind != SubtitleTrackKind.BITMAP
    val secondarySubId = state.effectiveSecondarySubId
    val selectedSecondary = secondaryCandidates.firstOrNull { it.id == secondarySubId }
    val secondaryValue = selectedSecondary?.let {
        it.title ?: stringResource(R.string.track_builtin_subtitle_fmt, it.id)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = stringResource(R.string.settings_subtitle_track),
            scopeLabel = SubtitleSettingItem.PRIMARY_SUBTITLE_TRACK.scope.displayLabel(),
        )
        GyroSettingsGroup {
            GyroRadioRow(
                title = stringResource(R.string.track_none_subtitle),
                selected = state.subtitleTracks.none { it.isSelected },
                onClick = { callbacks.onSelectTrack(TrackType.SUBTITLE, 0) },
            )

            state.subtitleTracks.forEach { track ->
                GyroGroupDivider()
                GyroRadioRow(
                    title = track.title ?: stringResource(R.string.track_builtin_subtitle_fmt, track.id),
                    subtitle = listOfNotNull(
                        subtitleKindLabel(track.subtitleKind),
                        track.lang?.uppercase(),
                        track.demuxDurationSec?.let { formatDuration((it * 1000.0).toLong()) },
                    ).joinToString(" · ").takeIf { it.isNotBlank() },
                    selected = track.isSelected,
                    onClick = { callbacks.onSelectTrack(TrackType.SUBTITLE, track.id) },
                )
            }

            if (secondaryCandidates.isNotEmpty()) {
                GyroGroupDivider()
                GyroNavigationRow(
                    title = stringResource(R.string.track_secondary_subtitle),
                    value = secondaryValue,
                    valueHighlighted = secondarySubId > 0,
                    onClick = { showSecondaryPicker = true },
                )

                if (secondarySubId > 0) {
                    GyroGroupDivider()
                    DelayCalibrationBlock(
                        label = "${stringResource(R.string.sub_secondary_delay_label)} · ${SubtitleSettingItem.SECONDARY_SUBTITLE_DELAY.scope.displayLabel()}",
                        currentSec = state.secondarySubDelaySec,
                        baselineSec = state.secondarySubDelayBaselineSec,
                        onValueChange = callbacks.onSetSecondarySubDelay,
                    )
                }
            }

            if (canExportEmbedded) {
                GyroGroupDivider()
                GyroActionRow(
                    title = stringResource(R.string.sub_export_embedded),
                    icon = GyroIcons.Download,
                    onClick = {
                        if (primaryTrack.subtitleKind == SubtitleTrackKind.TEXT_STYLED) {
                            showExportFormatPicker = true
                        } else {
                            callbacks.onExportEmbeddedSubtitle(false)
                        }
                    },
                )
            }
        }
    }

    if (showSecondaryPicker) {
        val noneOption = GyroOptionItem(
            title = stringResource(R.string.track_secondary_none),
            selected = secondarySubId <= 0,
        )
        val candidateOptions = secondaryCandidates.map { track ->
            val isBitmap = track.subtitleKind == SubtitleTrackKind.BITMAP
            GyroOptionItem(
                title = track.title ?: stringResource(R.string.track_builtin_subtitle_fmt, track.id),
                subtitle = if (isBitmap) {
                    stringResource(R.string.sub_secondary_bitmap_hint)
                } else {
                    listOfNotNull(
                        subtitleKindLabel(track.subtitleKind),
                        track.lang?.uppercase(),
                    ).joinToString(" · ").takeIf { it.isNotBlank() }
                },
                selected = secondarySubId == track.id,
                enabled = !isBitmap,
            )
        }
        GyroOptionBottomSheet(
            title = stringResource(R.string.track_secondary_subtitle),
            options = listOf(noneOption) + candidateOptions,
            onSelect = { index ->
                if (index == 0) {
                    callbacks.onSelectSecondarySubtitle(0)
                } else {
                    secondaryCandidates.getOrNull(index - 1)?.let { track ->
                        callbacks.onSelectSecondarySubtitle(track.id)
                    }
                }
                showSecondaryPicker = false
            },
            onDismiss = { showSecondaryPicker = false },
        )
    }

    if (showExportFormatPicker) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.sub_export_format_title),
            options = listOf(
                GyroOptionItem(
                    title = stringResource(R.string.sub_export_format_ass),
                    subtitle = stringResource(R.string.sub_export_format_ass_desc),
                    selected = true,
                ),
                GyroOptionItem(
                    title = stringResource(R.string.sub_export_format_srt),
                    subtitle = stringResource(R.string.sub_export_format_srt_desc),
                    selected = false,
                ),
            ),
            onSelect = { index ->
                showExportFormatPicker = false
                callbacks.onExportEmbeddedSubtitle(index == 0)
            },
            onDismiss = { showExportFormatPicker = false },
        )
    }
}

@Composable
private fun SubtitleAcquireAndAiSection(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(title = stringResource(R.string.sheet_section_sub_acquire))
        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.track_add_external_sub),
                icon = GyroIcons.Add,
                onClick = callbacks.onAddExternalSubtitle,
            )

            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.sub_online_search_title),
                icon = GyroIcons.Search,
                onClick = callbacks.onOpenOnlineSubtitleSearch,
            )

            if (state.aiSubtitlesAvailable) {
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                AiSubtitleEntryRow(state = state, callbacks = callbacks)
            }

            if (!state.isSubtitleFolderCovered) {
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroActionRow(
                    title = stringResource(R.string.subtitle_auto_match_grant_title),
                    icon = GyroIcons.SubtitlesOutline,
                    onClick = callbacks.onGrantSubtitleFolder,
                )
            }
        }
    }
}

@Composable
private fun AiSubtitleEntryRow(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    when (val trState = state.textTranslationState) {
        is TextSubtitleTranslationState.Extracting -> {
            CompactAiTranslationRow(
                label = stringResource(R.string.ai_subtitle_translate_extracting, trState.trackTitle),
                progress = null,
                onOpen = callbacks.onOpenAiSubtitlePanel,
                onCancel = callbacks.onCancelTextSubtitleTranslation,
            )
        }
        is TextSubtitleTranslationState.Translating -> {
            val progress = (trState.completedCues.toFloat() / trState.totalCues.coerceAtLeast(1)).coerceIn(0f, 1f)
            CompactAiTranslationRow(
                label = stringResource(
                    R.string.ai_subtitle_translate_compact_progress,
                    trState.completedCues,
                    trState.totalCues,
                ),
                progress = progress,
                onOpen = callbacks.onOpenAiSubtitlePanel,
                onCancel = callbacks.onCancelTextSubtitleTranslation,
            )
        }
        is TextSubtitleTranslationState.Failed,
        TextSubtitleTranslationState.Idle,
        -> {
            val statusValue = when {
                !state.aiSubtitleConfigured && !state.aiTextTranslationConfigured ->
                    stringResource(R.string.ai_subtitle_action_setup_now)
                state.aiSubtitleEnabled ->
                    stringResource(R.string.ai_subtitle_status_active_short)
                else -> null
            }
            GyroNavigationRow(
                title = stringResource(R.string.ai_subtitle_panel_title),
                value = statusValue,
                valueHighlighted = state.aiSubtitleEnabled,
                icon = GyroIcons.AutoAwesome,
                onClick = callbacks.onOpenAiSubtitlePanel,
            )
        }
    }
}

@Composable
private fun CompactAiTranslationRow(
    label: String,
    progress: Float?,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = GyroIcons.AutoAwesome,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = label,
                color = GyroColors.TextPrimary,
                style = GyroTypography.Body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
        Spacer(modifier = Modifier.height(4.dp))
        if (progress == null) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = GyroColors.Primary,
                trackColor = GyroColors.PanelTrack,
            )
        } else {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = GyroColors.Primary,
                trackColor = GyroColors.PanelTrack,
            )
        }
    }
}

@Composable
private fun SubtitleStyleSection(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    // Style availability depends on 'selected track type x override mode': bitmap tracks are never adjustable;
    // ASS tracks are fully locked in respect mode, only font size in scale mode, and fully effective in force mode.
    val kind = state.selectedSubtitleKind
    val mode = state.subAssOverrideMode
    val scaleApplies = when (kind) {
        SubtitleTrackKind.BITMAP -> false
        SubtitleTrackKind.TEXT_STYLED -> mode != SubAssOverrideMode.RESPECT
        SubtitleTrackKind.TEXT_PLAIN -> true
    }
    val styleApplies = when (kind) {
        SubtitleTrackKind.BITMAP -> false
        SubtitleTrackKind.TEXT_STYLED -> mode == SubAssOverrideMode.FORCE
        SubtitleTrackKind.TEXT_PLAIN -> true
    }
    val styleHint = when {
        kind == SubtitleTrackKind.BITMAP -> stringResource(R.string.sub_style_disabled_bitmap_hint)
        kind == SubtitleTrackKind.TEXT_STYLED && mode == SubAssOverrideMode.RESPECT ->
            stringResource(R.string.sub_style_ass_respect_hint)
        kind == SubtitleTrackKind.TEXT_STYLED && mode == SubAssOverrideMode.SCALE_ONLY ->
            stringResource(R.string.sub_style_ass_scale_hint)
        else -> null
    }

    val styleModified = abs(state.subScale - 1.0) >= 0.02 ||
        state.subPos != 100L ||
        !state.subColor.equals(SUBTITLE_COLOR_WHITE, ignoreCase = true) ||
        abs(state.subBorderSize - SUBTITLE_BORDER_SIZE_DEFAULT) >= 0.05 ||
        !state.subBackColor.equals(SUBTITLE_BACK_COLOR_TRANSPARENT, ignoreCase = true)

    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = stringResource(R.string.sheet_section_sub_style),
            scopeLabel = SubtitleSettingItem.SUBTITLE_STYLE.scope.displayLabel(),
            actionLabel = stringResource(R.string.action_reset),
            onActionClick = {
                callbacks.onSetSubScale(1.0)
                callbacks.onSetSubPos(100L)
                callbacks.onSetSubColor(SUBTITLE_COLOR_WHITE)
                callbacks.onSetSubBorderSize(SUBTITLE_BORDER_SIZE_DEFAULT)
                callbacks.onSetSubBackColor(SUBTITLE_BACK_COLOR_TRANSPARENT)
            },
            actionEnabled = styleModified && scaleApplies,
        )
        GyroSettingsGroup {
            SubtitleStyleForm(
                scaleApplies = scaleApplies,
                styleApplies = styleApplies,
                styleHint = styleHint,
                overrideMode = state.subAssOverrideMode,
                onSetOverrideMode = callbacks.onSetSubAssOverride,
                onApplyPreset = callbacks.onApplySubtitleStylePreset,
                scale = state.subScale,
                onSetScale = callbacks.onPreviewSubScale,
                onSetScaleFinished = callbacks.onSetSubScale,
                pos = state.subPos,
                onSetPos = callbacks.onPreviewSubPos,
                onSetPosFinished = callbacks.onSetSubPos,
                colorHex = state.subColor,
                onSetColor = callbacks.onSetSubColor,
                borderSize = state.subBorderSize,
                onSetBorderSize = callbacks.onPreviewSubBorderSize,
                onSetBorderSizeFinished = callbacks.onSetSubBorderSize,
                backColorHex = state.subBackColor,
                onSetBackColor = callbacks.onSetSubBackColor,
                showOverrideSelector = kind == SubtitleTrackKind.TEXT_STYLED,
                showAppearanceDetails = false,
            )
            if (state.effectiveSecondarySubId > 0) {
                GyroGroupDivider()
                val posLabel = if (state.secondarySubPos == 0L) {
                    stringResource(R.string.sub_secondary_pos_top)
                } else {
                    stringResource(R.string.sub_secondary_pos_pct_fmt, state.secondarySubPos.toInt())
                }
                GyroFineTuneSliderRow(
                    label = stringResource(R.string.sub_secondary_pos_label),
                    valueText = posLabel,
                    value = state.secondarySubPos.toFloat(),
                    valueRange = 0f..100f,
                    isModified = state.secondarySubPos != 0L,
                    onValueChange = { callbacks.onPreviewSecondarySubPos(it.roundToLong().coerceIn(0L, 100L)) },
                    onValueChangeFinished = { callbacks.onSetSecondarySubPos(it.roundToLong().coerceIn(0L, 100L)) },
                )
            }
        }
    }
}

@Composable
private fun SubtitleFontsEncodingSection(
    state: PlayerSubtitleSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    var showFontPicker by remember { mutableStateOf(false) }
    var showCodepageSheet by remember { mutableStateOf(false) }

    val codepageLabel = gyroSubtitleCodepageLabel(state.subCodepage)
    val fontLabel = state.subtitleFontFamily.ifBlank {
        stringResource(R.string.sub_font_family_default)
    }
    val fontCount = state.subtitleFonts.size

    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = stringResource(R.string.sheet_section_sub_fonts_encoding),
            scopeLabel = SubtitleSettingItem.SUBTITLE_FONTS_ENCODING.scope.displayLabel(),
        )
        GyroSettingsGroup {
            // Same interaction as the global settings page: selection-type settings always go 'row -> sheet'.
            GyroNavigationRow(
                title = stringResource(R.string.sub_font_family_title),
                subtitle = if (
                    state.selectedSubtitleKind == SubtitleTrackKind.TEXT_STYLED &&
                    state.subAssOverrideMode != SubAssOverrideMode.FORCE
                ) {
                    stringResource(R.string.sub_font_family_needs_override)
                } else {
                    null
                },
                value = fontLabel,
                icon = GyroIcons.SubtitlesOutline,
                onClick = { showFontPicker = true },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.sub_codepage_title),
                value = codepageLabel,
                icon = GyroIcons.Tune,
                onClick = { showCodepageSheet = true },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            val missingFontsSummary = when (state.missingSubtitleFonts.size) {
                0 -> null
                1 -> state.missingSubtitleFonts.first()
                else -> stringResource(
                    R.string.sub_missing_fonts_more_fmt,
                    state.missingSubtitleFonts.first(),
                    state.missingSubtitleFonts.size,
                )
            }
            GyroActionRow(
                title = stringResource(R.string.sub_fonts_import_action),
                subtitle = when {
                    missingFontsSummary != null ->
                        stringResource(R.string.sub_missing_fonts_settings_hint_fmt, missingFontsSummary)
                    fontCount > 0 ->
                        stringResource(R.string.sub_fonts_count_fmt, fontCount)
                    else -> null
                },
                icon = GyroIcons.Folder,
                onClick = callbacks.onImportSubtitleFonts,
            )
        }
    }

    if (showFontPicker) {
        SubtitleFontPickerSheet(
            fonts = state.subtitleFonts,
            selectedFamily = state.subtitleFontFamily,
            onSelect = { family ->
                callbacks.onSetSubtitleFontFamily(family)
                showFontPicker = false
            },
            onDismiss = { showFontPicker = false },
        )
    }

    if (showCodepageSheet) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.sub_codepage_title),
            options = GyroSubtitleCodepageOptions.map { (codepage, labelRes) ->
                GyroOptionItem(
                    title = stringResource(labelRes),
                    selected = state.subCodepage.equals(codepage, ignoreCase = true),
                )
            },
            onSelect = { index ->
                GyroSubtitleCodepageOptions.getOrNull(index)?.let { (codepage, _) ->
                    callbacks.onSetSubCodepage(codepage)
                }
                showCodepageSheet = false
            },
            onDismiss = { showCodepageSheet = false },
        )
    }
}

/** Track type badge label: text / effect / bitmap, prefixed to the row's language label. */
@Composable
private fun subtitleKindLabel(kind: SubtitleTrackKind): String = when (kind) {
    SubtitleTrackKind.TEXT_PLAIN -> stringResource(R.string.sub_kind_text)
    SubtitleTrackKind.TEXT_STYLED -> stringResource(R.string.sub_kind_styled)
    SubtitleTrackKind.BITMAP -> stringResource(R.string.sub_kind_bitmap)
}
