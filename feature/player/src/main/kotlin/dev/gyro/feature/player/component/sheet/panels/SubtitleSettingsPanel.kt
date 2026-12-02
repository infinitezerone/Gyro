package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroExpandableSection
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.SubtitleStyleForm
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.BuiltInSubtitleStylePresets
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SEMI
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SOLID
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_CYAN
import dev.gyro.core.model.SUBTITLE_COLOR_GREEN
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SUBTITLE_COLOR_YELLOW
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.DelayCalibrationBlock
import dev.gyro.feature.player.component.sheet.common.SheetActionRow
import dev.gyro.feature.player.component.sheet.common.formatDelayValue
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 「字幕」领域二级页，按「选轨 → 获取 → 样式 → 延迟与兼容」四组组织：
 * 1. 字幕轨道（纯选轨）+ 条件折叠的次字幕；
 * 2. 获取字幕（本地添加、在线搜索、同目录自动匹配）；
 * 3. 样式与位置（预览 + 视觉调整）；
 * 4. 字幕延迟 + 字体与编码（编码、自定义字体、覆盖原生特效）。
 */
@Composable
internal fun SubtitleSettingsPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val primaryTrack = state.subtitleTracks.firstOrNull { it.isSelected }
    val secondaryCandidates = primaryTrack
        ?.let { primary -> state.subtitleTracks.filter { it.id != primary.id } }
        .orEmpty()
    var secondaryExpanded by rememberSaveable { mutableStateOf(false) }
    var styleExpanded by rememberSaveable { mutableStateOf(false) }
    var delayExpanded by rememberSaveable { mutableStateOf(false) }
    var fontsAndEncodingExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PrimarySubtitlesSection(state = state, callbacks = callbacks)

        if (secondaryCandidates.isNotEmpty()) {
            SecondarySubtitleCard(
                secondarySubId = state.effectiveSecondarySubId,
                candidates = secondaryCandidates,
                onSelectSecondary = callbacks.onSelectSecondarySubtitle,
                expanded = secondaryExpanded,
                onToggle = { secondaryExpanded = !secondaryExpanded },
            )
        }

        SubtitleAcquireSection(state = state, callbacks = callbacks)

        SubtitleStyleCard(
            state = state,
            callbacks = callbacks,
            expanded = styleExpanded,
            onToggle = { styleExpanded = !styleExpanded },
        )

        SubtitleDelayCard(
            subDelaySec = state.subDelaySec,
            onSetSubDelay = callbacks.onSetSubDelay,
            expanded = delayExpanded,
            onToggle = { delayExpanded = !delayExpanded },
        )

        SubtitleFontsAndEncodingCard(
            state = state,
            callbacks = callbacks,
            expanded = fontsAndEncodingExpanded,
            onToggle = { fontsAndEncodingExpanded = !fontsAndEncodingExpanded },
        )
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
            SheetActionRow(
                title = stringResource(R.string.track_add_external_sub),
                icon = GyroIcons.Add,
                onClick = callbacks.onAddExternalSubtitle,
            )

            GyroGroupDivider(insetStart = 46.dp)
            GyroNavigationRow(
                title = stringResource(R.string.sub_online_search_title),
                subtitle = stringResource(R.string.sub_online_search_desc),
                icon = GyroIcons.Globe,
                onClick = callbacks.onOpenOnlineSubtitleSearch,
            )

            if (!state.isSubtitleFolderCovered) {
                GyroGroupDivider(insetStart = 46.dp)
                SheetActionRow(
                    title = stringResource(R.string.subtitle_auto_match_grant_title),
                    subtitle = stringResource(R.string.subtitle_auto_match_grant_desc),
                    icon = GyroIcons.SubtitlesOutline,
                    onClick = callbacks.onGrantSubtitleFolder,
                )
            }
        }
    }
}

@Composable
private fun SecondarySubtitleCard(
    secondarySubId: Int,
    candidates: List<dev.gyro.engine.model.TrackInfo>,
    onSelectSecondary: (Int) -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val activeTrack = candidates.firstOrNull { it.id == secondarySubId }
    val summary = activeTrack?.title
        ?: activeTrack?.let { stringResource(R.string.track_builtin_subtitle_fmt, it.id) }
        ?: stringResource(R.string.track_secondary_none)

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.track_secondary_subtitle),
            icon = GyroIcons.Subtitles,
            summary = summary,
            summaryHighlighted = secondarySubId > 0,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            GyroRadioRow(
                title = stringResource(R.string.track_secondary_none),
                selected = secondarySubId <= 0,
                onClick = { onSelectSecondary(0) },
            )
            candidates.forEach { track ->
                // mpv 的次字幕只渲染文本轨，位图轨选了也不会显示，直接置灰并说明。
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
                    onClick = { onSelectSecondary(track.id) },
                )
            }
        }
    }
}

@Composable
private fun SubtitleStyleCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val posLabel = when (state.subPos) {
        95L -> stringResource(R.string.sub_pos_raised)
        90L -> stringResource(R.string.sub_pos_middle)
        else -> stringResource(R.string.sub_pos_bottom)
    }
    val summary = if (state.subAssOverrideMode != SubAssOverrideMode.RESPECT) {
        val modeLabel = when (state.subAssOverrideMode) {
            SubAssOverrideMode.SCALE_ONLY -> stringResource(R.string.sub_ass_mode_scale)
            SubAssOverrideMode.FORCE -> stringResource(R.string.sub_ass_mode_force)
            else -> ""
        }
        "${String.format(Locale.US, "%.1fx", state.subScale)} · $posLabel · $modeLabel"
    } else {
        "${String.format(Locale.US, "%.1fx", state.subScale)} · $posLabel"
    }
    val highlighted = state.subAssOverrideMode != SubAssOverrideMode.RESPECT ||
        abs(state.subScale - 1.0) >= 0.05 ||
        state.subPos != 100L ||
        !state.subColor.equals(SUBTITLE_COLOR_WHITE, ignoreCase = true) ||
        abs(state.subBorderSize - SUBTITLE_BORDER_SIZE_DEFAULT) >= 0.05 ||
        !state.subBackColor.equals(SUBTITLE_BACK_COLOR_TRANSPARENT, ignoreCase = true)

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

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.sheet_section_sub_style),
            icon = GyroIcons.Tune,
            summary = summary,
            summaryHighlighted = highlighted,
            expanded = expanded,
            onToggle = onToggle,
        ) {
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
private fun SubtitleFontsAndEncodingCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val codepagePresets = listOf(
        SUBTITLE_CODEPAGE_AUTO to stringResource(R.string.sub_codepage_auto),
        "utf-8" to stringResource(R.string.sub_codepage_utf8),
        "gb18030" to stringResource(R.string.sub_codepage_gb18030),
        "big5" to stringResource(R.string.sub_codepage_big5),
        "shift-jis" to stringResource(R.string.sub_codepage_shift_jis),
        "euc-kr" to stringResource(R.string.sub_codepage_euc_kr),
    )
    val codepageLabel = codepagePresets
        .firstOrNull { (key, _) -> state.subCodepage.equals(key, ignoreCase = true) }
        ?.second
        ?: state.subCodepage.uppercase()
    val summary = if (state.subtitleFontCount > 0) {
        "$codepageLabel · ${stringResource(R.string.sub_fonts_count_fmt, state.subtitleFontCount)}"
    } else {
        codepageLabel
    }
    val highlighted = !state.subCodepage.equals(SUBTITLE_CODEPAGE_AUTO, ignoreCase = true) ||
        state.subtitleFontCount > 0

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.sheet_section_sub_fonts_encoding),
            icon = GyroIcons.SubtitlesOutline,
            summary = summary,
            summaryHighlighted = highlighted,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            GyroSectionHeader(
                title = stringResource(R.string.sub_codepage_title),
                horizontalPadding = 16.dp,
                modifier = Modifier.padding(top = 6.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                codepagePresets.chunked(3).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        rowItems.forEach { (codepage, label) ->
                            GyroChip(
                                label = label,
                                selected = state.subCodepage.equals(codepage, ignoreCase = true),
                                onClick = { callbacks.onSetSubCodepage(codepage) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            GyroGroupDivider()
            SheetActionRow(
                title = stringResource(R.string.sub_fonts_title),
                subtitle = if (state.subtitleFontCount > 0) {
                    stringResource(R.string.sub_fonts_count_fmt, state.subtitleFontCount)
                } else {
                    stringResource(R.string.sub_fonts_applying_hint)
                },
                icon = GyroIcons.Folder,
                onClick = callbacks.onImportSubtitleFonts,
            )
        }
    }
}

@Composable
private fun SubtitleDelayCard(
    subDelaySec: Double,
    onSetSubDelay: (Double) -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val isModified = abs(subDelaySec) >= 0.05
    val summary = if (isModified) {
        formatDelayValue(subDelaySec)
    } else {
        stringResource(R.string.delay_synced_label)
    }

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.sync_sub_delay),
            icon = GyroIcons.Sync,
            summary = summary,
            summaryHighlighted = isModified,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            DelayCalibrationBlock(
                label = stringResource(R.string.sync_sub_delay),
                currentSec = subDelaySec,
                onValueChange = onSetSubDelay,
            )
        }
    }
}

/** 轨道类型徽标文案：文本 / 特效 / 位图，拼在轨道行的语言标签前。 */
@Composable
private fun subtitleKindLabel(kind: SubtitleTrackKind): String = when (kind) {
    SubtitleTrackKind.TEXT_PLAIN -> stringResource(R.string.sub_kind_text)
    SubtitleTrackKind.TEXT_STYLED -> stringResource(R.string.sub_kind_styled)
    SubtitleTrackKind.BITMAP -> stringResource(R.string.sub_kind_bitmap)
}
