package dev.gyro.feature.settings

import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.LocalThemeRevealController
import dev.gyro.core.designsystem.component.SnackbarKind
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToStorageManagement: () -> Unit = {},
    onNavigateToDownloads: () -> Unit = {},
    onNavigateToBackupRestore: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudio: () -> Unit = {},
    onNavigateToSubtitle: () -> Unit = {},
    onNavigateToMpvConfig: () -> Unit = {},
    onNavigateToDiagnostics: () -> Unit = {},
    onNavigateToDebugMenu: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val customFolderCount by viewModel.customFolderCount.collectAsStateWithLifecycle()
    val permissionSnapshot by viewModel.mediaPermissionSnapshot.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    val engineCoreInfo by viewModel.engineCoreInfo.collectAsStateWithLifecycle()
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.refreshCacheSize()
    }
    SettingsContent(
        settings = settings,
        customFolderCount = customFolderCount,
        permissionSnapshot = permissionSnapshot,
        mpvConfigOptionCount = mpvConfOverriddenKeys.size,
        cacheBytes = cacheBytes,
        engineCoreInfo = engineCoreInfo,
        appVersionName = viewModel.appVersionName,
        onBack = onBack,
        onOpenFolderManagement = onOpenFolderManagement,
        onNavigateToStorageManagement = onNavigateToStorageManagement,
        onNavigateToDownloads = onNavigateToDownloads,
        onNavigateToBackupRestore = onNavigateToBackupRestore,
        onNavigateToGestures = onNavigateToGestures,
        onNavigateToVideoRendering = onNavigateToVideoRendering,
        onNavigateToAudio = onNavigateToAudio,
        onNavigateToSubtitle = onNavigateToSubtitle,
        onNavigateToMpvConfig = onNavigateToMpvConfig,
        onNavigateToDiagnostics = onNavigateToDiagnostics,
        onNavigateToDebugMenu = onNavigateToDebugMenu,
        onUpdateDeveloperOptionsEnabled = { viewModel.setDeveloperOptionsEnabled(it) },
        onUpdateThemeMode = { viewModel.setThemeMode(it) },
        onUpdateDynamicColor = { viewModel.setDynamicColor(it) },
        onUpdateAutoResume = { viewModel.setAutoResume(it) },
        onUpdateAutoPip = { viewModel.setAutoPip(it) },
        onUpdatePlaybackOrientation = { viewModel.setPlaybackOrientation(it) },
        onUpdateBackgroundAudio = { viewModel.setBackgroundAudio(it) },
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
    cacheBytes: Long? = null,
    engineCoreInfo: EngineCoreInfo = EngineCoreInfo(),
    appVersionName: String = "",
    onOpenFolderManagement: () -> Unit = {},
    onNavigateToStorageManagement: () -> Unit = {},
    onNavigateToDownloads: () -> Unit = {},
    onNavigateToBackupRestore: () -> Unit = {},
    onNavigateToGestures: () -> Unit = {},
    onNavigateToVideoRendering: () -> Unit = {},
    onNavigateToAudio: () -> Unit = {},
    onNavigateToSubtitle: () -> Unit = {},
    onNavigateToMpvConfig: () -> Unit = {},
    onNavigateToDiagnostics: () -> Unit = {},
    onNavigateToDebugMenu: () -> Unit = {},
    onUpdateDeveloperOptionsEnabled: (Boolean) -> Unit = {},
    onUpdateAutoPip: (Boolean) -> Unit = {},
    onUpdatePlaybackOrientation: (PlaybackOrientation) -> Unit = {},
    onUpdateBackgroundAudio: (Boolean) -> Unit = {},
    onUpdateThemeMode: (ThemeMode) -> Unit = {},
    onUpdateDynamicColor: (Boolean) -> Unit = {},
) {
    val isSystemDark = isSystemInDarkTheme()
    val followSystem = settings.themeMode == ThemeMode.SYSTEM
    val effectiveDark = GyroColors.IsDark
    val revealController = LocalThemeRevealController.current
    var dayNightIconCenter by remember { mutableStateOf(Offset.Zero) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showOrientationSheet by remember { mutableStateOf(false) }
    var appLanguageTag by remember { mutableStateOf(currentAppLanguageTag()) }
    var versionTapCount by remember { mutableIntStateOf(0) }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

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
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_playback_orientation),
                            value = playbackOrientationLabel(settings.playbackOrientationMode),
                            valueHighlighted = settings.playbackOrientationMode != PlaybackOrientation.BY_VIDEO,
                            icon = GyroIcons.ScreenRotation,
                            onClick = { showOrientationSheet = true },
                        )
                    }
                }
            }

            // 2. 音画与操控（四大核心子页统一收纳，入口保持干净不堆叠摘要）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_av_subtitles))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_rendering_entry_title),
                            icon = GyroIcons.FitScreen,
                            onClick = onNavigateToVideoRendering,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_audio_title),
                            icon = GyroIcons.AudioTrack,
                            onClick = onNavigateToAudio,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_subtitle_title),
                            icon = GyroIcons.Subtitles,
                            onClick = onNavigateToSubtitle,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_group_gestures_detail),
                            icon = GyroIcons.Tune,
                            onClick = onNavigateToGestures,
                        )
                    }
                }
            }

            // 3. 外观与语言
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_appearance_language))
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
                    }
                }
            }

            // 4. 存储与高级
            item {
                val localSourcesWarning = when {
                    permissionSnapshot.isPartial ->
                        stringResource(R.string.settings_sources_partial_only)
                    !permissionSnapshot.granted && customFolderCount == 0 ->
                        stringResource(R.string.settings_sources_none)
                    else -> ""
                }
                val mpvConfSummary = if (mpvConfigOptionCount > 0) {
                    stringResource(R.string.settings_mpv_conf_active_fmt, mpvConfigOptionCount)
                } else {
                    ""
                }

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_storage_advanced))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_folders_manage),
                            icon = GyroIcons.Folder,
                            value = localSourcesWarning,
                            valueHighlighted = localSourcesWarning.isNotBlank(),
                            onClick = onOpenFolderManagement,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        val cacheSizeLabel = cacheBytes?.takeIf { it > 0L }?.let { bytes ->
                            Formatter.formatShortFileSize(context, bytes)
                        }.orEmpty()
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_storage_management),
                            icon = GyroIcons.Delete,
                            value = cacheSizeLabel,
                            onClick = onNavigateToStorageManagement,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.downloads_title),
                            icon = GyroIcons.ArrowDownward,
                            onClick = onNavigateToDownloads,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_backup_restore),
                            icon = GyroIcons.Sync,
                            onClick = onNavigateToBackupRestore,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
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
                val engineCoreSummary = if (engineCoreInfo.mpvVersion.isNotBlank()) {
                    stringResource(
                        R.string.settings_engine_core_fmt,
                        engineCoreInfo.mpvVersion,
                        configuredLabel,
                    )
                } else {
                    stringResource(R.string.settings_engine_core_fallback, configuredLabel)
                }
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_about))
                    GyroSettingsGroup {
                        GyroInfoRow(
                            title = stringResource(R.string.settings_app_version),
                            value = appVersionName.ifBlank { stringResource(R.string.common_unknown) },
                            icon = GyroIcons.Info,
                            modifier = Modifier.clickable {
                                if (settings.developerOptionsEnabled) return@clickable
                                val next = versionTapCount + 1
                                if (next >= DEBUG_MENU_UNLOCK_TAPS) {
                                    versionTapCount = 0
                                    onUpdateDeveloperOptionsEnabled(true)
                                    coroutineScope.launch {
                                        snackbarHostState.showTransient(
                                            resources.getString(R.string.settings_debug_menu_unlocked_toast),
                                            SnackbarKind.CONFIRM,
                                        )
                                    }
                                } else {
                                    versionTapCount = next
                                    val remaining = DEBUG_MENU_UNLOCK_TAPS - next
                                    if (remaining <= DEBUG_MENU_HINT_THRESHOLD) {
                                        coroutineScope.launch {
                                            snackbarHostState.showTransient(
                                                resources.getString(
                                                    R.string.settings_debug_menu_remaining_taps_fmt,
                                                    remaining,
                                                ),
                                                SnackbarKind.CONFIRM,
                                            )
                                        }
                                    }
                                }
                            },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroInfoRow(
                            title = stringResource(R.string.settings_engine_core),
                            value = engineCoreSummary,
                            icon = GyroIcons.Movie,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_diagnostics),
                            icon = GyroIcons.Help,
                            onClick = onNavigateToDiagnostics,
                        )
                        if (settings.developerOptionsEnabled) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroNavigationRow(
                                title = stringResource(R.string.settings_debug_menu_title),
                                icon = GyroIcons.Tune,
                                onClick = onNavigateToDebugMenu,
                            )
                        }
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

    if (showOrientationSheet) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.settings_playback_orientation),
            options = PlaybackOrientation.entries.map { mode ->
                GyroOptionItem(
                    title = playbackOrientationLabel(mode),
                    selected = mode == settings.playbackOrientationMode,
                )
            },
            onSelect = { index ->
                PlaybackOrientation.entries.getOrNull(index)?.let(onUpdatePlaybackOrientation)
                showOrientationSheet = false
            },
            onDismiss = { showOrientationSheet = false },
        )
    }
}

private const val DEBUG_MENU_UNLOCK_TAPS = 3
private const val DEBUG_MENU_HINT_THRESHOLD = 2

@Composable
private fun playbackOrientationLabel(mode: PlaybackOrientation): String = when (mode) {
    PlaybackOrientation.SYSTEM -> stringResource(R.string.orientation_system)
    PlaybackOrientation.BY_VIDEO -> stringResource(R.string.orientation_by_video)
    PlaybackOrientation.LANDSCAPE -> stringResource(R.string.orientation_landscape)
}
