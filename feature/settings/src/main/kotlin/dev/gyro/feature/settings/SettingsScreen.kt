package dev.gyro.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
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
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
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
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val customFolderCount by viewModel.customFolderCount.collectAsStateWithLifecycle()
    val permissionSnapshot by viewModel.mediaPermissionSnapshot.collectAsStateWithLifecycle()
    SettingsContent(
        settings = settings,
        customFolderCount = customFolderCount,
        permissionSnapshot = permissionSnapshot,
        onBack = onBack,
        onOpenFolderManagement = onOpenFolderManagement,
        onNavigateToGestures = onNavigateToGestures,
        onNavigateToVideoRendering = onNavigateToVideoRendering,
        onNavigateToAudio = onNavigateToAudio,
        onNavigateToSubtitle = onNavigateToSubtitle,
        onUpdateThemeMode = { viewModel.setThemeMode(it) },
        onUpdateAutoResume = { viewModel.setAutoResume(it) },
        onUpdateAutoPip = { viewModel.setAutoPip(it) },
        onUpdateBackgroundAudio = { viewModel.setBackgroundAudio(it) },
        onUpdateGestures = { viewModel.setGesturesEnabled(it) },
        modifier = modifier,
    )
}

@Composable
fun SettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateAutoResume: (Boolean) -> Unit,
    onUpdateGestures: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    customFolderCount: Int? = 0,
    permissionSnapshot: MediaPermissionSnapshot = MediaPermissionSnapshot(),
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudio: () -> Unit = {},
    onNavigateToSubtitle: () -> Unit = {},
    onUpdateAutoPip: (Boolean) -> Unit = {},
    onUpdateBackgroundAudio: (Boolean) -> Unit = {},
    onUpdateThemeMode: (ThemeMode) -> Unit = {},
) {
    var showThemePicker by remember { mutableStateOf(false) }

    if (showThemePicker) {
        val themeOptions = listOf(
            GyroOptionItem(
                title = stringResource(R.string.settings_theme_system),
                selected = settings.themeMode == ThemeMode.SYSTEM,
            ),
            GyroOptionItem(
                title = stringResource(R.string.settings_theme_light),
                selected = settings.themeMode == ThemeMode.LIGHT,
            ),
            GyroOptionItem(
                title = stringResource(R.string.settings_theme_dark),
                selected = settings.themeMode == ThemeMode.DARK,
            ),
        )
        GyroOptionBottomSheet(
            title = stringResource(R.string.settings_theme_mode),
            options = themeOptions,
            onSelect = { idx ->
                val mode = when (idx) {
                    0 -> ThemeMode.SYSTEM
                    1 -> ThemeMode.LIGHT
                    else -> ThemeMode.DARK
                }
                onUpdateThemeMode(mode)
                showThemePicker = false
            },
            onDismiss = { showThemePicker = false },
        )
    }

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
            // 1. 播放行为与触控手势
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
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_bg_audio),
                            icon = GyroIcons.Headphones,
                            checked = settings.backgroundAudio,
                            onCheckedChange = onUpdateBackgroundAudio,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gestures_enabled),
                            icon = GyroIcons.Tune,
                            checked = settings.gesturesEnabled,
                            onCheckedChange = onUpdateGestures,
                        )
                        AnimatedVisibility(
                            visible = settings.gesturesEnabled,
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                        ) {
                            Column {
                                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                GyroNavigationRow(
                                    title = stringResource(R.string.settings_group_gestures_detail),
                                    icon = GyroIcons.Settings,
                                    value = stringResource(
                                        R.string.settings_gesture_summary_fmt,
                                        settings.gestureConfig.doubleTapSeekSeconds,
                                        settings.gestureConfig.longPressSpeed,
                                    ),
                                    onClick = onNavigateToGestures,
                                )
                            }
                        }
                    }
                }
            }

            // 2. 音画与字幕（与播放页三大核心域对齐：解码与画质 / 音频 / 字幕）
            item {
                val hwShort = when (settings.defaultHwdecMode) {
                    HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.settings_hwdec_active_mediacodec)
                    HwdecMode.HARDWARE_COPY -> stringResource(R.string.settings_hwdec_active_copy)
                    HwdecMode.SOFTWARE -> stringResource(R.string.settings_hwdec_active_sw)
                }
                val hdrShort = when (settings.hdrOutput) {
                    HdrOutputMode.SDR -> stringResource(R.string.settings_hdr_active_sdr)
                    else -> stringResource(R.string.settings_hdr_active_auto)
                }
                val isRenderingCustomized = settings.defaultHwdecMode != HwdecMode.HARDWARE_DIRECT ||
                    settings.hdrOutput == HdrOutputMode.SDR ||
                    settings.highQualityRendering ||
                    settings.videoScalePreset != VideoScale.BILINEAR ||
                    settings.toneMapping != ToneMappingAlgorithm.AUTO ||
                    settings.interpolation ||
                    settings.deband

                val isAudioCustomized = settings.preferredAudioLanguages.isNotBlank() ||
                    settings.nightMode ||
                    settings.audioPassthrough
                val audioSummary = if (!isAudioCustomized) {
                    stringResource(R.string.sheet_status_default)
                } else {
                    buildList {
                        if (settings.preferredAudioLanguages.isNotBlank()) {
                            add(languageDisplayLabel(settings.preferredAudioLanguages))
                        }
                        if (settings.audioPassthrough) add(stringResource(R.string.hub_audio_passthrough))
                        if (settings.nightMode) add(stringResource(R.string.audio_loudness_leveling))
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
                            value = "$hwShort · $hdrShort",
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
                    }
                }
            }

            // 3. 通用（外观主题 + 本地来源管理）
            item {
                val currentModeLabel = when (settings.themeMode) {
                    ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                    ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                    ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                }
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
                            title = stringResource(R.string.settings_theme_mode),
                            icon = GyroIcons.ColorTone,
                            value = currentModeLabel,
                            onClick = { showThemePicker = true },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_folders_manage),
                            icon = GyroIcons.Folder,
                            value = localSourcesSummary,
                            valueHighlighted = permissionSnapshot.isPartial ||
                                (!permissionSnapshot.granted && customFolderCount == 0),
                            onClick = onOpenFolderManagement,
                        )
                    }
                }
            }

            // 4. 关于
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_about))
                    GyroSettingsGroup {
                        GyroInfoRow(
                            title = stringResource(R.string.settings_app_version),
                            value = "1.0.0",
                            icon = GyroIcons.Info,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroInfoRow(
                            title = stringResource(R.string.settings_engine_core),
                            value = stringResource(R.string.settings_engine_core_val),
                            icon = GyroIcons.Movie,
                        )
                    }
                }
            }
        }
    }
}
