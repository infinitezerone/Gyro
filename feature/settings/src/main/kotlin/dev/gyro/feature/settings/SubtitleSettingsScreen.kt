package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.component.settings.GyroColorChipRow
import dev.gyro.core.designsystem.component.overlay.GyroColorPickerDialog
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.ui.component.overlay.SubtitleFontPickerSheet
import dev.gyro.core.ui.component.settings.SubtitlePreviewCard
import dev.gyro.core.designsystem.component.overlay.parseGyroHexColor
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.BuiltInSubtitleStylePresets
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SEMI
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SOLID
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_CYAN
import dev.gyro.core.model.SUBTITLE_COLOR_GREEN
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SUBTITLE_COLOR_YELLOW
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

@Composable
fun SubtitleSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToOnlineSubtitleSources: () -> Unit = {},
    onNavigateToAiSubtitleSettings: () -> Unit = {},
    onNavigateToSubtitleFonts: () -> Unit = {},
    onNavigateToMpvConfig: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val subtitleFonts by viewModel.subtitleFonts.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current

    SubtitleSettingsContent(
        settings = settings,
        onBack = onBack,
        onUpdateSubAutoLoad = viewModel::setSubAutoLoad,
        onUpdatePreferredSubtitleLanguages = viewModel::setPreferredSubtitleLanguages,
        onUpdateSubtitleScale = viewModel::setSubtitleScale,
        onUpdateSubtitlePositionPercent = viewModel::setSubtitlePositionPercent,
        onUpdateSubAssOverride = viewModel::setSubAssOverride,
        onUpdateSubtitleColor = viewModel::setSubtitleColor,
        onUpdateSubtitleBorderSize = viewModel::setSubtitleBorderSize,
        onUpdateSubtitleBackColor = viewModel::setSubtitleBackColor,
        onUpdateSubtitleFontFamily = viewModel::setSubtitleFontFamily,
        subtitleFonts = subtitleFonts,
        onOpenSubtitleFonts = onNavigateToSubtitleFonts,
        onOpenOnlineSubtitleSources = onNavigateToOnlineSubtitleSources,
        onOpenAiSubtitleSettings = onNavigateToAiSubtitleSettings,
        aiSubtitlesAvailable = viewModel.aiSubtitlesEnabled,
        onApplyStylePreset = viewModel::applySubtitleStylePreset,
        onSaveStylePreset = viewModel::saveSubtitleStylePreset,
        onDeleteStylePreset = viewModel::deleteSubtitleStylePreset,
        mpvConfOverriddenKeys = mpvConfOverriddenKeys,
        onNavigateToMpvConfig = onNavigateToMpvConfig,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

@Composable
fun SubtitleSettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateSubAutoLoad: (Boolean) -> Unit,
    onUpdatePreferredSubtitleLanguages: (String) -> Unit,
    onUpdateSubtitleScale: (Double) -> Unit,
    onUpdateSubtitlePositionPercent: (Long) -> Unit,
    onUpdateSubAssOverride: (SubAssOverrideMode) -> Unit,
    modifier: Modifier = Modifier,
    onUpdateSubtitleColor: (String) -> Unit = {},
    onUpdateSubtitleBorderSize: (Double) -> Unit = {},
    onUpdateSubtitleBackColor: (String) -> Unit = {},
    onUpdateSubtitleFontFamily: (String) -> Unit = {},
    subtitleFonts: List<SubtitleFont> = emptyList(),
    onOpenSubtitleFonts: () -> Unit = {},
    onOpenOnlineSubtitleSources: () -> Unit = {},
    onOpenAiSubtitleSettings: () -> Unit = {},
    aiSubtitlesAvailable: Boolean = true,
    onApplyStylePreset: (SubtitleStylePreset) -> Unit = {},
    onSaveStylePreset: (SubtitleStylePreset) -> Unit = {},
    onDeleteStylePreset: (String) -> Unit = {},
    mpvConfOverriddenKeys: Set<String> = emptySet(),
    onNavigateToMpvConfig: () -> Unit = {},
    snackbarHostState: SnackbarHostState = LocalSnackbarHostState.current,
) {
    var showCustomDialog by remember { mutableStateOf(false) }
    var showFontPicker by remember { mutableStateOf(false) }
    val activeSubtitleMpvKeys = remember(mpvConfOverriddenKeys) {
        mpvConfOverriddenKeys.filter { it in MpvConfig.SUBTITLE_UI_KEYS }.sorted()
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_subtitle_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            if (activeSubtitleMpvKeys.isNotEmpty()) {
                item {
                    GyroMpvConfBanner(
                        overriddenKeys = activeSubtitleMpvKeys,
                        subtitle = stringResource(R.string.mpv_config_banner_settings_hint),
                        onClick = onNavigateToMpvConfig,
                    )
                }
            }
            // 1. Subtitle sources: loading policy, language and online sources (encoding is a per-file exceptional switch, kept in the player sheet only)
            item {
                val enabledBuiltInNames = OnlineSubtitleSourceId.entries.mapNotNull { sourceId ->
                    val cfg = settings.onlineSubtitleSources[sourceId.key]
                    if (sourceId.isEnabled(cfg)) sourceId.displayName else null
                }
                val enabledCustomNames = settings.customOnlineSubtitleSources
                    .filter { it.enabled && it.name.isNotBlank() && it.searchUrlTemplate.isNotBlank() }
                    .map { it.name }
                val enabledAllNames = enabledBuiltInNames + enabledCustomNames

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_subtitle_source))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_sub_autoload),
                            icon = GyroIcons.Subtitles,
                            checked = settings.subAutoLoad,
                            onCheckedChange = onUpdateSubAutoLoad,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_preferred_sub_lang),
                            value = languageDisplayLabel(settings.preferredSubtitleLanguages),
                            icon = GyroIcons.Globe,
                            onClick = { showCustomDialog = true },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_online_sources_title),
                            value = if (enabledAllNames.isEmpty()) {
                                stringResource(R.string.sub_online_source_not_configured)
                            } else {
                                enabledAllNames.joinToString(", ")
                            },
                            icon = GyroIcons.Cloud,
                            onClick = onOpenOnlineSubtitleSources,
                        )
                        if (aiSubtitlesAvailable) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroNavigationRow(
                                title = stringResource(R.string.ai_subtitle_settings_title),
                                value = stringResource(
                                    if (settings.aiSubtitle.enabled) {
                                        R.string.local_source_status_enabled
                                    } else {
                                        R.string.local_source_status_disabled
                                    },
                                ),
                                icon = GyroIcons.AutoAwesome,
                                onClick = onOpenAiSubtitleSettings,
                            )
                        }
                    }
                }
            }

            // 2. Subtitle appearance: preview stage + presets + font/size/position + color details + ASS override toggle
            item {
                SubtitleAppearanceSection(
                    settings = settings,
                    onOpenFontPicker = { showFontPicker = true },
                    onApplyStylePreset = onApplyStylePreset,
                    onUpdateSubAssOverride = onUpdateSubAssOverride,
                    onUpdateSubtitleScale = onUpdateSubtitleScale,
                    onUpdateSubtitlePositionPercent = onUpdateSubtitlePositionPercent,
                    onUpdateSubtitleColor = onUpdateSubtitleColor,
                    onUpdateSubtitleBorderSize = onUpdateSubtitleBorderSize,
                    onUpdateSubtitleBackColor = onUpdateSubtitleBackColor,
                )
            }

            // 3. Font library: standalone resource management entry (not mixed into subtitle sources or option sheets)
            item {
                GyroSettingsGroup {
                    GyroNavigationRow(
                        title = stringResource(R.string.sub_fonts_title),
                        value = if (subtitleFonts.isEmpty()) {
                            stringResource(R.string.sub_fonts_empty)
                        } else {
                            stringResource(R.string.sub_fonts_count_fmt, subtitleFonts.size)
                        },
                        icon = GyroIcons.Folder,
                        onClick = onOpenSubtitleFonts,
                    )
                }
            }
        }
    }

    if (showFontPicker) {
        SubtitleFontPickerSheet(
            fonts = subtitleFonts,
            selectedFamily = settings.subtitleFontFamily,
            onSelect = { family ->
                onUpdateSubtitleFontFamily(family)
                showFontPicker = false
            },
            onDismiss = { showFontPicker = false },
        )
    }

    if (showCustomDialog) {
        CustomLanguageDialog(
            title = stringResource(R.string.settings_preferred_sub_lang),
            initialValue = settings.preferredSubtitleLanguages,
            onConfirm = { cleaned ->
                onUpdatePreferredSubtitleLanguages(cleaned)
                showCustomDialog = false
            },
            onDismiss = { showCustomDialog = false },
        )
    }

}

@Composable
private fun SubtitleAppearanceSection(
    settings: UserSettings,
    onOpenFontPicker: () -> Unit,
    onApplyStylePreset: (SubtitleStylePreset) -> Unit,
    onUpdateSubAssOverride: (SubAssOverrideMode) -> Unit,
    onUpdateSubtitleScale: (Double) -> Unit,
    onUpdateSubtitlePositionPercent: (Long) -> Unit,
    onUpdateSubtitleColor: (String) -> Unit,
    onUpdateSubtitleBorderSize: (Double) -> Unit,
    onUpdateSubtitleBackColor: (String) -> Unit,
) {
    var previewScale by remember(settings.subtitleScale) { mutableDoubleStateOf(settings.subtitleScale) }
    var previewPos by remember(settings.subtitlePositionPercent) { mutableLongStateOf(settings.subtitlePositionPercent) }
    var previewBorderSize by remember(settings.subtitleBorderSize) { mutableDoubleStateOf(settings.subtitleBorderSize) }
    var showTextColorPicker by remember { mutableStateOf(false) }
    var showBackColorPicker by remember { mutableStateOf(false) }

    val overrideModes = listOf(
        SubAssOverrideMode.RESPECT,
        SubAssOverrideMode.SCALE_ONLY,
        SubAssOverrideMode.FORCE,
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        // Standalone preview stage + monospace preset chips right below (with an active-scope explainer bubble)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GyroSectionHeader(
                title = stringResource(R.string.settings_sub_default_style),
                infoTooltip = stringResource(R.string.tooltip_sub_appearance_scope),
            )
            SubtitlePreviewCard(
                fontScale = previewScale,
                subPos = previewPos,
                textColorHex = settings.subtitleColor,
                borderSize = previewBorderSize,
                backColorHex = settings.subtitleBackColor,
                frameAspectRatio = 2.05f,
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BuiltInSubtitleStylePresets.all.forEach { preset ->
                    val labelRes = when (preset.id) {
                        BuiltInSubtitleStylePresets.ID_CINEMA_YELLOW ->
                            R.string.sub_style_preset_cinema_yellow
                        BuiltInSubtitleStylePresets.ID_HIGH_CONTRAST ->
                            R.string.sub_style_preset_high_contrast
                        else -> R.string.sub_style_preset_standard
                    }
                    GyroChip(
                        label = stringResource(labelRes),
                        selected = preset.matches(
                            scale = previewScale,
                            positionPercent = previewPos,
                            colorHex = settings.subtitleColor,
                            borderSize = previewBorderSize,
                            backColorHex = settings.subtitleBackColor,
                        ),
                        dotColor = parseGyroHexColor(preset.colorHex, GyroColors.TextPrimary),
                        onClick = { onApplyStylePreset(preset) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Card 1: font and layout (appearance only)
        GyroSettingsGroup {
            GyroNavigationRow(
                title = stringResource(R.string.sub_font_family_title),
                value = settings.subtitleFontFamily.ifBlank {
                    stringResource(R.string.sub_font_family_default)
                },
                icon = GyroIcons.SubtitlesOutline,
                onClick = onOpenFontPicker,
            )
            GyroGroupDivider()
            GyroFineTuneSliderRow(
                label = stringResource(R.string.sub_scale_section),
                valueText = "${String.format(Locale.US, "%.2f", previewScale)}x",
                value = previewScale.toFloat(),
                valueRange = 0.5f..3.0f,
                step = 0.05f,
                snapValue = 1.0f,
                snapThreshold = 0.06f,
                isModified = abs(previewScale - 1.0) >= 0.05,
                onValueChange = { raw -> previewScale = (round(raw * 20f) / 20f).toDouble() },
                onValueChangeFinished = { raw ->
                    val value = (round(raw * 20f) / 20f).toDouble()
                    previewScale = value
                    onUpdateSubtitleScale(value)
                },
            )
            GyroGroupDivider()
            GyroFineTuneSliderRow(
                label = stringResource(R.string.sub_pos_title),
                valueText = "$previewPos%",
                value = previewPos.toFloat(),
                valueRange = 0f..100f,
                step = 1f,
                snapValue = 100f,
                snapThreshold = 2f,
                isModified = previewPos != 100L,
                onValueChange = { raw -> previewPos = raw.roundToInt().toLong().coerceIn(0L, 100L) },
                onValueChangeFinished = { raw ->
                    val value = raw.roundToInt().toLong().coerceIn(0L, 100L)
                    previewPos = value
                    onUpdateSubtitlePositionPercent(value)
                },
            )
        }

        // Card 2: color details (low-frequency fine-tuning)
        GyroSettingsGroup {
            GyroSectionHeader(
                title = stringResource(R.string.sub_color_title),
                horizontalPadding = GyroDimens.ContentInset,
                modifier = Modifier.padding(top = 6.dp),
            )
            GyroColorChipRow(
                presets = listOf(
                    SUBTITLE_COLOR_WHITE to stringResource(R.string.sub_color_white),
                    SUBTITLE_COLOR_YELLOW to stringResource(R.string.sub_color_yellow),
                    SUBTITLE_COLOR_CYAN to stringResource(R.string.sub_color_cyan),
                    SUBTITLE_COLOR_GREEN to stringResource(R.string.sub_color_green),
                ),
                currentHex = settings.subtitleColor,
                customLabel = stringResource(R.string.sub_color_custom),
                onSelect = onUpdateSubtitleColor,
                onCustom = { showTextColorPicker = true },
            )
            GyroGroupDivider()
            GyroFineTuneSliderRow(
                label = stringResource(R.string.sub_border_title),
                valueText = String.format(Locale.US, "%.1f", previewBorderSize),
                value = previewBorderSize.toFloat(),
                valueRange = 0f..6f,
                step = 0.1f,
                snapValue = 0f,
                snapThreshold = 0.15f,
                isModified = abs(previewBorderSize - SUBTITLE_BORDER_SIZE_DEFAULT) >= 0.05,
                onValueChange = { raw -> previewBorderSize = (round(raw * 10f) / 10f).toDouble() },
                onValueChangeFinished = { raw ->
                    val value = (round(raw * 10f) / 10f).toDouble()
                    previewBorderSize = value
                    onUpdateSubtitleBorderSize(value)
                },
            )
            GyroGroupDivider()
            GyroSectionHeader(
                title = stringResource(R.string.sub_back_color_title),
                horizontalPadding = GyroDimens.ContentInset,
                modifier = Modifier.padding(top = 6.dp),
            )
            GyroColorChipRow(
                presets = listOf(
                    SUBTITLE_BACK_COLOR_TRANSPARENT to stringResource(R.string.sub_back_transparent),
                    SUBTITLE_BACK_COLOR_SEMI to stringResource(R.string.sub_back_semi),
                    SUBTITLE_BACK_COLOR_SOLID to stringResource(R.string.sub_back_solid),
                ),
                currentHex = settings.subtitleBackColor,
                customLabel = stringResource(R.string.sub_color_custom),
                onSelect = onUpdateSubtitleBackColor,
                onCustom = { showBackColorPicker = true },
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }

        // Card 3: whether the appearance above applies to ASS effect subtitles
        GyroSettingsGroup {
            GyroSectionHeader(
                title = stringResource(R.string.sub_ass_override_mode_title),
                infoTooltip = stringResource(R.string.tooltip_sub_ass_override),
                horizontalPadding = GyroDimens.ContentInset,
                modifier = Modifier.padding(top = 6.dp),
            )
            GyroSegmentedControl(
                options = listOf(
                    stringResource(R.string.sub_ass_mode_respect),
                    stringResource(R.string.sub_ass_mode_scale),
                    stringResource(R.string.sub_ass_mode_force),
                ),
                selectedIndex = overrideModes.indexOf(settings.subAssOverrideLevel).coerceAtLeast(0),
                onSelect = { idx -> onUpdateSubAssOverride(overrideModes[idx]) },
                modifier = Modifier.padding(
                    start = GyroDimens.ContentInset,
                    end = GyroDimens.ContentInset,
                    top = 4.dp,
                    bottom = 12.dp,
                ),
            )
        }
    }

    if (showTextColorPicker) {
        GyroColorPickerDialog(
            title = stringResource(R.string.sub_color_title),
            initialColorHex = settings.subtitleColor,
            onConfirm = { hex ->
                onUpdateSubtitleColor(hex)
                showTextColorPicker = false
            },
            onDismiss = { showTextColorPicker = false },
        )
    }

    if (showBackColorPicker) {
        GyroColorPickerDialog(
            title = stringResource(R.string.sub_back_color_title),
            initialColorHex = settings.subtitleBackColor,
            onConfirm = { hex ->
                onUpdateSubtitleBackColor(hex)
                showBackColorPicker = false
            },
            onDismiss = { showBackColorPicker = false },
        )
    }
}
