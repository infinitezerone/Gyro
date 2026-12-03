package dev.gyro.feature.settings

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.BackgroundPlaybackSwitchRow
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroDayNightIcon
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroInfoRow
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalThemeRevealController
import dev.gyro.core.designsystem.component.ScreenshotIncludeSubtitlesSwitchRow
import dev.gyro.core.designsystem.component.hwdecShortLabel
import dev.gyro.core.designsystem.component.isEqualizerModified
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.GamutMappingMode
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale
import java.util.Locale
import kotlin.math.abs

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudio: () -> Unit = {},
    onNavigateToSubtitle: () -> Unit = {},
    onNavigateToMpvConfig: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val customFolderCount by viewModel.customFolderCount.collectAsStateWithLifecycle()
    val permissionSnapshot by viewModel.mediaPermissionSnapshot.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    val engineCoreInfo by viewModel.engineCoreInfo.collectAsStateWithLifecycle()
    SettingsContent(
        settings = settings,
        customFolderCount = customFolderCount,
        permissionSnapshot = permissionSnapshot,
        mpvConfigOptionCount = mpvConfOverriddenKeys.size,
        engineCoreInfo = engineCoreInfo,
        appVersionName = viewModel.appVersionName,
        onBack = onBack,
        onOpenFolderManagement = onOpenFolderManagement,
        onNavigateToGestures = onNavigateToGestures,
        onNavigateToVideoRendering = onNavigateToVideoRendering,
        onNavigateToAudio = onNavigateToAudio,
        onNavigateToSubtitle = onNavigateToSubtitle,
        onNavigateToMpvConfig = onNavigateToMpvConfig,
        onUpdateThemeMode = { viewModel.setThemeMode(it) },
        onUpdateDynamicColor = { viewModel.setDynamicColor(it) },
        onUpdateAutoResume = { viewModel.setAutoResume(it) },
        onUpdateAutoPip = { viewModel.setAutoPip(it) },
        onUpdateBackgroundAudio = { viewModel.setBackgroundAudio(it) },
        onUpdateScreenshotIncludeSubtitles = { viewModel.setScreenshotIncludeSubtitles(it) },
        modifier = modifier,
    )
}

@Composable
fun SettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateAutoResume: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    customFolderCount: Int? = 0,
    permissionSnapshot: MediaPermissionSnapshot = MediaPermissionSnapshot(),
    mpvConfigOptionCount: Int = 0,
    engineCoreInfo: EngineCoreInfo = EngineCoreInfo(),
    appVersionName: String = "",
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudio: () -> Unit = {},
    onNavigateToSubtitle: () -> Unit = {},
    onNavigateToMpvConfig: () -> Unit = {},
    onUpdateAutoPip: (Boolean) -> Unit = {},
    onUpdateBackgroundAudio: (Boolean) -> Unit = {},
    onUpdateScreenshotIncludeSubtitles: (Boolean) -> Unit = {},
    onUpdateThemeMode: (ThemeMode) -> Unit = {},
    onUpdateDynamicColor: (Boolean) -> Unit = {},
) {
    val isSystemDark = isSystemInDarkTheme()
    val followSystem = settings.themeMode == ThemeMode.SYSTEM
    val effectiveDark = GyroColors.IsDark
    val revealController = LocalThemeRevealController.current
    var dayNightIconCenter by remember { mutableStateOf(Offset.Zero) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var appLanguageTag by remember { mutableStateOf(currentAppLanguageTag()) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            // 1. 播放（纯开关分组）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_playback))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_auto_resume),
                            icon = GyroIcons.Play,
                            checked = settings.autoResume,
                            onCheckedChange = onUpdateAutoResume,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_auto_pip),
                            icon = GyroIcons.Pip,
                            checked = settings.autoPip,
                            onCheckedChange = onUpdateAutoPip,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        BackgroundPlaybackSwitchRow(
                            checked = settings.backgroundAudio,
                            onCheckedChange = onUpdateBackgroundAudio,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        ScreenshotIncludeSubtitlesSwitchRow(
                            checked = settings.screenshotIncludeSubtitles,
                            onCheckedChange = onUpdateScreenshotIncludeSubtitles,
                        )
                    }
                }
            }

            // 2. 音画与操控（四大核心子页统一收纳）
            item {
                val hwShort = hwdecShortLabel(settings.defaultHwdecMode)
                val hdrShort = when (settings.hdrOutput) {
                    HdrOutputMode.SDR -> stringResource(R.string.settings_hdr_active_sdr)
                    else -> stringResource(R.string.settings_hdr_active_auto)
                }
                val backendMode = settings.renderBackendMode
                val isRenderingCustomized = settings.defaultHwdecMode != HwdecMode.HARDWARE_DIRECT ||
                    settings.hdrOutput == HdrOutputMode.SDR ||
                    backendMode != RenderBackendMode.GPU ||
                    settings.highQualityRendering ||
                    settings.videoScalePreset != VideoScale.BILINEAR ||
                    settings.toneMapping != ToneMappingAlgorithm.AUTO ||
                    settings.gamutMapping != GamutMappingMode.AUTO ||
                    settings.inverseToneMapping ||
                    settings.interpolation ||
                    settings.deband
                val renderingSummary = if (backendMode == RenderBackendMode.GPU_NEXT) {
                    "$hwShort · $hdrShort · ${backendMode.persistedKey}"
                } else {
                    "$hwShort · $hdrShort"
                }

                val eqModified = isEqualizerModified(settings.equalizerGains)
                val isAudioCustomized = settings.preferredAudioLanguages.isNotBlank() ||
                    settings.nightMode ||
                    settings.stereoDownmix ||
                    settings.audioNormalizeDownmix ||
                    settings.audioPassthrough ||
                    eqModified
                val audioSummary = if (!isAudioCustomized) {
                    stringResource(R.string.sheet_status_default)
                } else {
                    buildList {
                        if (settings.preferredAudioLanguages.isNotBlank()) {
                            add(languageDisplayLabel(settings.preferredAudioLanguages))
                        }
                        if (settings.stereoDownmix) add(stringResource(R.string.hub_stereo_downmix))
                        if (settings.audioNormalizeDownmix) add(stringResource(R.string.audio_normalize_downmix))
                        if (settings.audioPassthrough) add(stringResource(R.string.hub_audio_passthrough))
                        if (settings.nightMode) add(stringResource(R.string.audio_loudness_leveling))
                        if (eqModified) add(stringResource(R.string.audio_equalizer))
                    }.take(2).joinToString(" · ")
                }

                val isSubtitleCustomized = !settings.subAutoLoad ||
                    settings.preferredSubtitleLanguages.isNotBlank() ||
                    !settings.subtitleCodepage.equals(SUBTITLE_CODEPAGE_AUTO, ignoreCase = true) ||
                    abs(settings.subtitleScale - 1.0) >= 0.05 ||
                    settings.subtitlePositionPercent != 100L ||
                    settings.subAssOverrideLevel != SubAssOverrideMode.RESPECT
                val subtitleSummary = if (!isSubtitleCustomized) {
                    stringResource(R.string.sheet_status_default)
                } else {
                    buildList {
                        if (settings.preferredSubtitleLanguages.isNotBlank()) {
                            add(languageDisplayLabel(settings.preferredSubtitleLanguages))
                        }
                        if (abs(settings.subtitleScale - 1.0) >= 0.05) {
                            add(String.format(Locale.US, "%.1fx", settings.subtitleScale))
                        }
                        if (!settings.subAutoLoad) add(stringResource(R.string.common_off))
                    }.ifEmpty {
                        listOf(stringResource(R.string.sheet_status_custom))
                    }.take(2).joinToString(" · ")
                }

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_av_subtitles))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_rendering_entry_title),
                            icon = GyroIcons.FitScreen,
                            value = renderingSummary,
                            valueHighlighted = isRenderingCustomized,
                            onClick = onNavigateToVideoRendering,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_audio_title),
                            icon = GyroIcons.AudioTrack,
                            value = audioSummary,
                            valueHighlighted = isAudioCustomized,
                            onClick = onNavigateToAudio,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_subtitle_title),
                            icon = GyroIcons.Subtitles,
                            value = subtitleSummary,
                            valueHighlighted = isSubtitleCustomized,
                            onClick = onNavigateToSubtitle,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_group_gestures_detail),
                            icon = GyroIcons.Tune,
                            value = if (!settings.gesturesEnabled) {
                                stringResource(R.string.common_off)
                            } else {
                                stringResource(
                                    R.string.settings_gesture_summary_fmt,
                                    settings.gestureConfig.doubleTapSeekSeconds,
                                    settings.gestureConfig.longPressSpeed,
                                )
                            },
                            valueHighlighted = !settings.gesturesEnabled,
                            onClick = onNavigateToGestures,
                        )
                    }
                }
            }

            // 3. 通用（外观主题 + 本地来源管理）
            item {
                val localSourcesSummary = when {
                    customFolderCount == null -> when {
                        permissionSnapshot.isPartial ->
                            stringResource(R.string.settings_sources_partial_only)
                        permissionSnapshot.granted ->
                            stringResource(R.string.settings_sources_mediastore_only)
                        else -> ""
                    }
                    permissionSnapshot.isPartial && customFolderCount > 0 ->
                        stringResource(R.string.settings_sources_partial_and_saf_fmt, customFolderCount)
                    permissionSnapshot.isPartial ->
                        stringResource(R.string.settings_sources_partial_only)
                    permissionSnapshot.granted && customFolderCount > 0 ->
                        stringResource(R.string.settings_sources_mediastore_and_saf_fmt, customFolderCount)
                    permissionSnapshot.granted ->
                        stringResource(R.string.settings_sources_mediastore_only)
                    customFolderCount > 0 ->
                        stringResource(R.string.settings_sources_saf_only_fmt, customFolderCount)
                    else ->
                        stringResource(R.string.settings_sources_none)
                }

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_general))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_language),
                            value = AppLanguageOptions
                                .firstOrNull { it.tag.equals(appLanguageTag, ignoreCase = true) }
                                ?.let { stringResource(it.labelRes) }
                                ?: stringResource(R.string.settings_language_system),
                            valueHighlighted = appLanguageTag.isNotBlank(),
                            icon = GyroIcons.Globe,
                            onClick = { showLanguageSheet = true },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_theme_system),
                            icon = GyroIcons.ColorTone,
                            checked = followSystem,
                            onCheckedChange = { follow ->
                                val target = if (follow) {
                                    ThemeMode.SYSTEM
                                } else if (effectiveDark) {
                                    ThemeMode.DARK
                                } else {
                                    ThemeMode.LIGHT
                                }
                                val changesVisualTheme = follow && effectiveDark != isSystemDark
                                if (changesVisualTheme && revealController != null) {
                                    revealController.revealFrom(dayNightIconCenter) {
                                        onUpdateThemeMode(target)
                                    }
                                } else {
                                    onUpdateThemeMode(target)
                                }
                            },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_theme_dark),
                            checked = effectiveDark,
                            leadingContent = {
                                GyroDayNightIcon(
                                    isDark = effectiveDark,
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        val pos = coords.positionInWindow()
                                        dayNightIconCenter = Offset(
                                            x = pos.x + coords.size.width / 2f,
                                            y = pos.y + coords.size.height / 2f,
                                        )
                                    },
                                )
                            },
                            onCheckedChange = { dark ->
                                val target = if (dark) ThemeMode.DARK else ThemeMode.LIGHT
                                if (revealController != null) {
                                    revealController.revealFrom(dayNightIconCenter) {
                                        onUpdateThemeMode(target)
                                    }
                                } else {
                                    onUpdateThemeMode(target)
                                }
                            },
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroSwitchRow(
                                title = stringResource(R.string.settings_dynamic_color),
                                icon = GyroIcons.ColorTone,
                                checked = settings.dynamicColor,
                                onCheckedChange = onUpdateDynamicColor,
                            )
                        }
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_folders_manage),
                            icon = GyroIcons.Folder,
                            value = localSourcesSummary,
                            valueHighlighted = permissionSnapshot.isPartial ||
                                (!permissionSnapshot.granted && customFolderCount == 0),
                            onClick = onOpenFolderManagement,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        val mpvConfSummary = if (mpvConfigOptionCount > 0) {
                            stringResource(R.string.settings_mpv_conf_active_fmt, mpvConfigOptionCount)
                        } else {
                            stringResource(R.string.settings_mpv_conf_default)
                        }
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_mpv_conf),
                            icon = GyroIcons.Tune,
                            value = mpvConfSummary,
                            valueHighlighted = mpvConfigOptionCount > 0,
                            onClick = onNavigateToMpvConfig,
                        )
                    }
                }
            }

            // 4. 关于
            item {
                val configuredLabel = when (settings.renderBackendMode) {
                    RenderBackendMode.GPU -> stringResource(R.string.settings_engine_render_backend_gpu)
                    RenderBackendMode.GPU_NEXT -> stringResource(R.string.settings_engine_render_backend_gpu_next)
                }
                val activeLabel = when (engineCoreInfo.activeRenderBackend) {
                    RenderBackendMode.GPU -> stringResource(R.string.settings_engine_render_backend_gpu)
                    RenderBackendMode.GPU_NEXT -> stringResource(R.string.settings_engine_render_backend_gpu_next)
                }
                val backendDisplay = if (
                    engineCoreInfo.isNativeInitialized &&
                    engineCoreInfo.activeRenderBackend != settings.renderBackendMode
                ) {
                    stringResource(
                        R.string.settings_engine_render_backend_fallback_fmt,
                        configuredLabel,
                        activeLabel,
                    )
                } else {
                    configuredLabel
                }
                val engineCoreSummary = if (engineCoreInfo.mpvVersion.isNotBlank()) {
                    stringResource(
                        R.string.settings_engine_core_fmt,
                        engineCoreInfo.mpvVersion,
                        backendDisplay,
                    )
                } else {
                    stringResource(R.string.settings_engine_core_fallback, backendDisplay)
                }
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_about))
                    GyroSettingsGroup {
                        GyroInfoRow(
                            title = stringResource(R.string.settings_app_version),
                            value = appVersionName.ifBlank { stringResource(R.string.common_unknown) },
                            icon = GyroIcons.Info,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroInfoRow(
                            title = stringResource(R.string.settings_engine_core),
                            value = engineCoreSummary,
                            icon = GyroIcons.Movie,
                        )
                    }
                }
            }
        }
    }

    if (showLanguageSheet) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.settings_language),
            options = AppLanguageOptions.map { option ->
                GyroOptionItem(
                    title = stringResource(option.labelRes),
                    selected = option.tag.equals(appLanguageTag, ignoreCase = true),
                )
            },
            onSelect = { index ->
                AppLanguageOptions.getOrNull(index)?.let { option ->
                    appLanguageTag = option.tag
                    applyAppLanguage(option.tag)
                }
                showLanguageSheet = false
            },
            onDismiss = { showLanguageSheet = false },
        )
    }
}
