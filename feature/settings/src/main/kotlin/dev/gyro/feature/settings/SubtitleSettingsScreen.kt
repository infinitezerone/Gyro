package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.DanmakuServiceConfigDialog
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSubtitleCodepageOptions
import dev.gyro.core.designsystem.component.SubtitleFontPickerSheet
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.SubtitlePreviewCard
import dev.gyro.core.designsystem.component.SubtitleStyleForm
import dev.gyro.core.designsystem.component.gyroSubtitleCodepageLabel
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings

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
        onUpdateSubtitleCodepage = viewModel::setSubtitleCodepage,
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
        onUpdateDanmakuEnabled = viewModel::setDanmakuEnabled,
        onUpdateDanmakuConfig = viewModel::setDanmakuConfig,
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
    onUpdateSubtitleCodepage: (String) -> Unit = {},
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
    onUpdateDanmakuEnabled: (Boolean) -> Unit = {},
    onUpdateDanmakuConfig: (DanmakuConfig) -> Unit = {},
    snackbarHostState: SnackbarHostState = LocalSnackbarHostState.current,
) {
    var showCustomDialog by remember { mutableStateOf(false) }
    var showFontPicker by remember { mutableStateOf(false) }
    var showCodepageSheet by remember { mutableStateOf(false) }
    var showDanmakuServiceDialog by remember { mutableStateOf(false) }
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
            // 1. 字幕来源：加载策略、语言、在线源与编码
            item {
                val isCodepageCustomized = !settings.subtitleCodepage.equals(
                    SUBTITLE_CODEPAGE_AUTO,
                    ignoreCase = true,
                )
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
                            valueHighlighted = settings.preferredSubtitleLanguages.isNotBlank(),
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
                            valueHighlighted = enabledAllNames.isNotEmpty(),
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
                                valueHighlighted = settings.aiSubtitle.enabled,
                                icon = GyroIcons.AutoAwesome,
                                onClick = onOpenAiSubtitleSettings,
                            )
                        }
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_codepage_title),
                            value = gyroSubtitleCodepageLabel(settings.subtitleCodepage),
                            valueHighlighted = isCodepageCustomized,
                            icon = GyroIcons.SubtitlesOutline,
                            onClick = { showCodepageSheet = true },
                        )
                    }
                }
            }

            // 2. 字体：先选用哪个，再进库管理
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_subtitle_fonts))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_font_family_title),
                            subtitle = if (settings.subAssOverrideLevel != SubAssOverrideMode.FORCE) {
                                stringResource(R.string.sub_font_family_needs_override)
                            } else {
                                null
                            },
                            value = settings.subtitleFontFamily.ifBlank {
                                stringResource(R.string.sub_font_family_default)
                            },
                            valueHighlighted = settings.subtitleFontFamily.isNotBlank(),
                            icon = GyroIcons.SubtitlesOutline,
                            onClick = { showFontPicker = true },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_fonts_title),
                            value = if (subtitleFonts.isEmpty()) {
                                stringResource(R.string.sub_fonts_empty)
                            } else {
                                stringResource(R.string.sub_fonts_count_fmt, subtitleFonts.size)
                            },
                            valueHighlighted = subtitleFonts.isNotEmpty(),
                            icon = GyroIcons.Folder,
                            onClick = onOpenSubtitleFonts,
                        )
                    }
                }
            }

            // 3. 字幕样式：预览 + 参数 + ASS 覆盖
            item {
                var previewScale by remember(settings.subtitleScale) { mutableDoubleStateOf(settings.subtitleScale) }
                var previewPos by remember(settings.subtitlePositionPercent) { mutableLongStateOf(settings.subtitlePositionPercent) }
                var previewBorderSize by remember(settings.subtitleBorderSize) { mutableDoubleStateOf(settings.subtitleBorderSize) }

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_sub_default_style))
                    GyroSettingsGroup {
                        SubtitlePreviewCard(
                            fontScale = previewScale,
                            subPos = previewPos,
                            textColorHex = settings.subtitleColor,
                            borderSize = previewBorderSize,
                            backColorHex = settings.subtitleBackColor,
                            modifier = Modifier.padding(
                                start = GyroDimens.ContentInset,
                                end = GyroDimens.ContentInset,
                                top = 12.dp,
                                bottom = 6.dp,
                            ),
                        )

                        SubtitleStyleForm(
                            scaleApplies = true,
                            styleApplies = true,
                            styleHint = null,
                            overrideMode = settings.subAssOverrideLevel,
                            onSetOverrideMode = onUpdateSubAssOverride,
                            userPresets = settings.subtitleStylePresets,
                            onApplyPreset = onApplyStylePreset,
                            onSavePreset = onSaveStylePreset,
                            onDeletePreset = onDeleteStylePreset,
                            scale = previewScale,
                            onSetScale = { previewScale = it },
                            onSetScaleFinished = onUpdateSubtitleScale,
                            pos = previewPos,
                            onSetPos = { previewPos = it },
                            onSetPosFinished = onUpdateSubtitlePositionPercent,
                            colorHex = settings.subtitleColor,
                            onSetColor = onUpdateSubtitleColor,
                            borderSize = previewBorderSize,
                            onSetBorderSize = { previewBorderSize = it },
                            onSetBorderSizeFinished = onUpdateSubtitleBorderSize,
                            backColorHex = settings.subtitleBackColor,
                            onSetBackColor = onUpdateSubtitleBackColor,
                        )
                    }
                }
            }

            // 4. 弹幕：默认开关与弹弹play 服务配置
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.hub_group_danmaku))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.danmaku_enable),
                            icon = GyroIcons.Danmaku,
                            checked = settings.danmakuEnabled,
                            onCheckedChange = onUpdateDanmakuEnabled,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.danmaku_service_title),
                            subtitle = stringResource(R.string.danmaku_service_subtitle),
                            icon = GyroIcons.Cloud,
                            value = settings.danmakuConfig.configuredEndpoint
                                .removePrefix("https://")
                                .removePrefix("http://")
                                .ifBlank { stringResource(R.string.danmaku_service_unconfigured) },
                            valueHighlighted = settings.danmakuConfig.isConfigured,
                            onClick = { showDanmakuServiceDialog = true },
                        )
                    }
                }
            }
        }
    }

    if (showCodepageSheet) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.sub_codepage_title),
            options = GyroSubtitleCodepageOptions.map { (codepage, labelRes) ->
                GyroOptionItem(
                    title = stringResource(labelRes),
                    selected = settings.subtitleCodepage.equals(codepage, ignoreCase = true),
                )
            },
            onSelect = { index ->
                GyroSubtitleCodepageOptions.getOrNull(index)?.let { (codepage, _) ->
                    onUpdateSubtitleCodepage(codepage)
                }
                showCodepageSheet = false
            },
            onDismiss = { showCodepageSheet = false },
        )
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

    if (showDanmakuServiceDialog) {
        DanmakuServiceConfigDialog(
            currentConfig = settings.danmakuConfig,
            onSave = onUpdateDanmakuConfig,
            onDismiss = { showDanmakuServiceDialog = false },
        )
    }

}
