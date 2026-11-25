package dev.gyro.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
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
import dev.gyro.core.designsystem.component.PartialPermissionActionSheet
import dev.gyro.core.designsystem.component.openAppPermissionSettings
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale
import kotlin.math.abs

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudioSubtitle: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    SettingsContent(
        settings = settings,
        onBack = onBack,
        onOpenFolderManagement = onOpenFolderManagement,
        onNavigateToGestures = onNavigateToGestures,
        onNavigateToVideoRendering = onNavigateToVideoRendering,
        onNavigateToAudioSubtitle = onNavigateToAudioSubtitle,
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
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudioSubtitle: () -> Unit = {},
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
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_title),
                onBack = onBack,
            )
        },
    ) {
        val topClearance = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
            GyroFloatingPageScaffoldDefaults.ContentTopClearance + 4.dp
        val bottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topClearance, bottom = bottomClearance),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 0. 外观与主题
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_appearance))
                    GyroSettingsGroup {
                        val currentModeLabel = when (settings.themeMode) {
                            ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                            ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                            ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                        }
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_theme_mode),
                            subtitle = currentModeLabel,
                            icon = GyroIcons.ColorTone,
                            onClick = { showThemePicker = true },
                        )
                    }
                }
            }

            // 1. 播放与媒体库
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_playback_library))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_auto_resume),
                            subtitle = stringResource(R.string.settings_auto_resume_desc),
                            icon = GyroIcons.Play,
                            checked = settings.autoResume,
                            onCheckedChange = onUpdateAutoResume,
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_auto_pip),
                            subtitle = stringResource(R.string.settings_auto_pip_desc),
                            icon = GyroIcons.Pip,
                            checked = settings.autoPip,
                            onCheckedChange = onUpdateAutoPip,
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_bg_audio),
                            subtitle = stringResource(R.string.settings_bg_audio_desc),
                            icon = GyroIcons.Headphones,
                            checked = settings.backgroundAudio,
                            onCheckedChange = onUpdateBackgroundAudio,
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_folders_manage),
                            subtitle = stringResource(R.string.settings_folders_manage_desc),
                            icon = GyroIcons.Folder,
                            onClick = onOpenFolderManagement,
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        val context = LocalContext.current
                        val lifecycleOwner = LocalLifecycleOwner.current
                        var permissionTick by remember { mutableStateOf(0) }
                        var showPartialPermissionSheet by remember { mutableStateOf(false) }
                        val openAppSettings = remember(context) {
                            {
                                openAppPermissionSettings(context)
                            }
                        }
                        val partialPermissionLauncher = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.RequestMultiplePermissions()
                        ) {
                            permissionTick++
                        }
                        DisposableEffect(lifecycleOwner) {
                            val observer = LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_RESUME) {
                                    permissionTick++
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(observer)
                            }
                        }
                        val hasFullPermission = remember(context, permissionTick) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
                            } else {
                                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                            }
                        }
                        val hasPartialPermission = remember(context, hasFullPermission, permissionTick) {
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                                !hasFullPermission &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
                        }
                        if (showPartialPermissionSheet) {
                            PartialPermissionActionSheet(
                                onSelectMore = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                        partialPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.READ_MEDIA_VIDEO,
                                                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                                            )
                                        )
                                    }
                                },
                                onOpenSettings = openAppSettings,
                                onDismiss = { showPartialPermissionSheet = false },
                            )
                        }
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_permission_media),
                            subtitle = when {
                                hasFullPermission -> stringResource(R.string.settings_permission_full_desc)
                                hasPartialPermission -> stringResource(R.string.settings_permission_partial_desc)
                                else -> stringResource(R.string.settings_permission_none_desc)
                            },
                            icon = GyroIcons.LockOpen,
                            value = when {
                                hasFullPermission -> stringResource(R.string.settings_permission_full)
                                hasPartialPermission -> stringResource(R.string.settings_permission_partial)
                                else -> stringResource(R.string.settings_permission_none)
                            },
                            valueHighlighted = hasPartialPermission || !hasFullPermission,
                            onClick = {
                                if (hasPartialPermission) {
                                    showPartialPermissionSheet = true
                                } else {
                                    openAppSettings()
                                }
                            },
                        )
                    }
                }
            }

            // 2. 音频与字幕（渐进式披露：1 行带摘要入口，细节收进二级页）
            item {
                val isAudioSubCustomized = settings.nightMode ||
                    settings.audioPassthrough ||
                    !settings.subAutoLoad ||
                    settings.preferredAudioLanguages.isNotBlank() ||
                    settings.preferredSubtitleLanguages.isNotBlank() ||
                    abs(settings.subtitleScale - 1.0) >= 0.05 ||
                    settings.subtitlePositionPercent != 100L ||
                    settings.subAssOverride
                val audioSubSummary = if (!isAudioSubCustomized) {
                    stringResource(R.string.settings_audio_subtitle_summary_default)
                } else {
                    buildList {
                        if (settings.preferredAudioLanguages.isNotBlank()) {
                            add(languageDisplayLabel(settings.preferredAudioLanguages))
                        }
                        if (settings.preferredSubtitleLanguages.isNotBlank()) {
                            add(languageDisplayLabel(settings.preferredSubtitleLanguages))
                        }
                        if (settings.audioPassthrough) add(stringResource(R.string.hub_audio_passthrough))
                        if (settings.nightMode) add(stringResource(R.string.audio_loudness_leveling))
                        if (abs(settings.subtitleScale - 1.0) >= 0.05) {
                            add(String.format(java.util.Locale.US, "%.1fx", settings.subtitleScale))
                        }
                        if (!settings.subAutoLoad) add(stringResource(R.string.sheet_status_custom))
                    }.ifEmpty {
                        listOf(stringResource(R.string.sheet_status_custom))
                    }.take(2).joinToString(" · ")
                }

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_audio_subtitle))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_audio_subtitle_entry_title),
                            subtitle = stringResource(R.string.settings_audio_subtitle_entry_desc),
                            icon = GyroIcons.Subtitles,
                            value = audioSubSummary,
                            valueHighlighted = isAudioSubCustomized,
                            onClick = onNavigateToAudioSubtitle,
                        )
                    }
                }
            }

            // 3. 手势控制（开关联动：关闭总开关时平滑收起明细入口）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_gestures))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gestures_enabled),
                            subtitle = stringResource(R.string.settings_gestures_enabled_desc),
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
                                GyroGroupDivider(insetStart = 46.dp)
                                GyroNavigationRow(
                                    title = stringResource(R.string.settings_group_gestures_detail),
                                    subtitle = stringResource(R.string.settings_group_gestures_detail_desc),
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

            // 3. 解码与视频渲染（渐进式披露：首页只留 1 行带摘要入口，细节迁入二级页）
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

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_decoder))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_rendering_entry_title),
                            subtitle = stringResource(R.string.settings_rendering_entry_desc),
                            icon = GyroIcons.Memory,
                            value = "$hwShort · $hdrShort",
                            valueHighlighted = isRenderingCustomized,
                            onClick = onNavigateToVideoRendering,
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
                        GyroGroupDivider(insetStart = 46.dp)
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
