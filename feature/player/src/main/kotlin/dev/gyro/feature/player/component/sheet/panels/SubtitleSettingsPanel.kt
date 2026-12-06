package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSubtitleCodepageOptions
import dev.gyro.core.designsystem.component.SubtitleFontPickerSheet
import dev.gyro.core.designsystem.component.SubtitleStyleForm
import dev.gyro.core.designsystem.component.gyroSubtitleCodepageLabel
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.DelayCalibrationBlock
import dev.gyro.feature.player.component.sheet.common.formatDelayValue
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 「字幕」领域二级页：
 * 1. 字幕轨道（纯选轨）
 * 2. 获取字幕（本地添加、在线搜索、同目录自动匹配）
 * 3. 次级工具：次字幕（就地展开，有候选轨时显示）、样式与位置、字幕延迟（就地展开）、字体与编码。
 */
@Composable
internal fun SubtitleSettingsPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit = {},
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

    val activeSecondaryTrack = secondaryCandidates.firstOrNull { it.id == state.effectiveSecondarySubId }
    val secondarySummary = activeSecondaryTrack?.let {
        it.title ?: stringResource(R.string.track_builtin_subtitle_fmt, it.id)
    }.orEmpty()

    val styleCustomized = state.subAssOverrideMode != SubAssOverrideMode.RESPECT ||
        abs(state.subScale - 1.0) >= 0.05 ||
        state.subPos != 100L ||
        !state.subColor.equals(SUBTITLE_COLOR_WHITE, ignoreCase = true) ||
        abs(state.subBorderSize - SUBTITLE_BORDER_SIZE_DEFAULT) >= 0.05 ||
        !state.subBackColor.equals(SUBTITLE_BACK_COLOR_TRANSPARENT, ignoreCase = true)

    val delayModified = abs(state.subDelaySec) >= 0.05
    val delaySummary = if (delayModified) formatDelayValue(state.subDelaySec) else ""

    val isCodepageCustomized = !state.subCodepage.equals(SUBTITLE_CODEPAGE_AUTO, ignoreCase = true)
    val fontCodepageSummary = buildList {
        if (state.subtitleFontFamily.isNotBlank()) add(state.subtitleFontFamily)
        if (isCodepageCustomized) add(gyroSubtitleCodepageLabel(state.subCodepage))
    }.joinToString(" · ")

    var secondaryExpanded by rememberSaveable { mutableStateOf(false) }
    var delayExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activeSubtitleMpvKeys.isNotEmpty()) {
            GyroMpvConfBanner(
                overriddenKeys = activeSubtitleMpvKeys,
                subtitle = stringResource(R.string.mpv_config_banner_player_hint),
            )
        }
        if (state.subtitleTracks.isEmpty()) {
            SubtitleAcquireSection(state = state, callbacks = callbacks)
        } else {
            PrimarySubtitlesSection(state = state, callbacks = callbacks)
            SubtitleAcquireSection(state = state, callbacks = callbacks)
        }

        GyroSettingsGroup {
            var needsDivider = false
            if (secondaryCandidates.isNotEmpty()) {
                val secondarySubId = state.effectiveSecondarySubId
                GyroNavigationRow(
                    title = stringResource(R.string.track_secondary_subtitle),
                    icon = GyroIcons.Subtitles,
                    value = secondarySummary,
                    valueHighlighted = secondarySummary.isNotBlank(),
                    onClick = { secondaryExpanded = !secondaryExpanded },
                )
                AnimatedVisibility(
                    visible = secondaryExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GyroGroupDivider()
                        GyroRadioRow(
                            title = stringResource(R.string.track_secondary_none),
                            selected = secondarySubId <= 0,
                            onClick = { callbacks.onSelectSecondarySubtitle(0) },
                        )
                        secondaryCandidates.forEach { track ->
                            val isBitmap = track.subtitleKind == SubtitleTrackKind.BITMAP
                            GyroGroupDivider()
                            GyroRadioRow(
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
                                onClick = { callbacks.onSelectSecondarySubtitle(track.id) },
                            )
                        }
                        if (secondarySubId > 0) {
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
                            GyroGroupDivider()
                            DelayCalibrationBlock(
                                label = stringResource(R.string.sub_secondary_delay_label),
                                currentSec = state.secondarySubDelaySec,
                                onValueChange = callbacks.onSetSecondarySubDelay,
                            )
                        }
                    }
                }
                needsDivider = true
            }
            if (needsDivider) GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.sheet_section_sub_style),
                icon = GyroIcons.Tune,
                value = if (styleCustomized) stringResource(R.string.sheet_status_custom) else "",
                valueHighlighted = styleCustomized,
                onClick = { onNavigate(PlayerSheetRoute.SUBTITLE_STYLE) },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.sync_sub_delay),
                icon = GyroIcons.Sync,
                value = delaySummary,
                valueHighlighted = delayModified,
                onClick = { delayExpanded = !delayExpanded },
            )
            AnimatedVisibility(
                visible = delayExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GyroGroupDivider()
                    DelayCalibrationBlock(
                        label = stringResource(R.string.sync_sub_delay),
                        currentSec = state.subDelaySec,
                        onValueChange = callbacks.onSetSubDelay,
                    )
                }
            }
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.sheet_section_sub_fonts_encoding),
                icon = GyroIcons.SubtitlesOutline,
                value = fontCodepageSummary,
                valueHighlighted = fontCodepageSummary.isNotBlank(),
                onClick = { onNavigate(PlayerSheetRoute.SUBTITLE_FONTS_ENCODING) },
            )
        }
    }
}

@Composable
private fun PrimarySubtitlesSection(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.settings_subtitle_track))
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
        }
    }
}

@Composable
private fun SubtitleAcquireSection(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.sheet_section_sub_acquire))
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
internal fun SubtitleStyleSubPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    // 样式可用性由「选中轨类型 × 覆盖模式」决定：位图轨永远不可调；
    // ASS 轨在尊重脚本时全部不可调，仅缩放时只有字号生效，强制时全部生效。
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
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GyroSettingsGroup {
            SubtitleStyleForm(
                scaleApplies = scaleApplies,
                styleApplies = styleApplies,
                styleHint = styleHint,
                overrideMode = state.subAssOverrideMode,
                onSetOverrideMode = callbacks.onSetSubAssOverride,
                userPresets = state.subtitleStylePresets,
                onApplyPreset = callbacks.onApplySubtitleStylePreset,
                onSavePreset = callbacks.onSaveSubtitleStylePreset,
                onDeletePreset = callbacks.onDeleteSubtitleStylePreset,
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
            )
        }
    }
}

@Composable
internal fun SubtitleFontsEncodingSubPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    var showFontPicker by remember { mutableStateOf(false) }
    var showCodepageSheet by remember { mutableStateOf(false) }

    val codepageLabel = gyroSubtitleCodepageLabel(state.subCodepage)
    val fontLabel = state.subtitleFontFamily.ifBlank {
        stringResource(R.string.sub_font_family_default)
    }
    val fontCount = state.subtitleFonts.size
    val isCodepageCustomized = !state.subCodepage.equals(SUBTITLE_CODEPAGE_AUTO, ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GyroSettingsGroup {
            // 与全局设置页保持同一套交互：选择类配置一律「行 → 弹层」。
            GyroNavigationRow(
                title = stringResource(R.string.sub_font_family_title),
                subtitle = if (state.subAssOverrideMode != SubAssOverrideMode.FORCE) {
                    stringResource(R.string.sub_font_family_needs_override)
                } else {
                    null
                },
                value = fontLabel,
                valueHighlighted = state.subtitleFontFamily.isNotBlank(),
                icon = GyroIcons.SubtitlesOutline,
                onClick = { showFontPicker = true },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.sub_codepage_title),
                value = codepageLabel,
                valueHighlighted = isCodepageCustomized,
                icon = GyroIcons.Tune,
                onClick = { showCodepageSheet = true },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.sub_fonts_import_action),
                subtitle = if (fontCount > 0) {
                    stringResource(R.string.sub_fonts_count_fmt, fontCount)
                } else {
                    null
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

/** 轨道类型徽标文案：文本 / 特效 / 位图，拼在轨道行的语言标签前。 */
@Composable
private fun subtitleKindLabel(kind: SubtitleTrackKind): String = when (kind) {
    SubtitleTrackKind.TEXT_PLAIN -> stringResource(R.string.sub_kind_text)
    SubtitleTrackKind.TEXT_STYLED -> stringResource(R.string.sub_kind_styled)
    SubtitleTrackKind.BITMAP -> stringResource(R.string.sub_kind_bitmap)
}
