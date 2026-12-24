package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.SnackbarKind
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.launch

@Composable
fun DebugMenuScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    onNavigateToMpvConfig: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()

    DebugMenuContent(
        settings = settings,
        mpvConfOverriddenKeys = mpvConfOverriddenKeys,
        onBack = onBack,
        onNavigateToDiagnostics = onNavigateToDiagnostics,
        onNavigateToMpvConfig = onNavigateToMpvConfig,
        onUpdateVerboseLogging = { viewModel.setVerboseLogging(it) },
        onUpdateRenderBackend = { viewModel.setRenderBackend(it) },
        onUpdateToneMapping = { viewModel.setToneMappingAlgorithm(it) },
        onUpdateInverseToneMapping = { viewModel.setInverseToneMapping(it) },
        onResetExperimentalRendering = {
            viewModel.resetExperimentalRendering()
            coroutineScope.launch {
                snackbarHostState.showTransient(
                    resources.getString(R.string.settings_debug_menu_reset_done_toast),
                    SnackbarKind.CONFIRM,
                )
            }
        },
        onHideDebugMenu = {
            viewModel.setDeveloperOptionsEnabled(false)
            onBack()
        },
        modifier = modifier,
    )
}

@Composable
fun DebugMenuContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    onNavigateToMpvConfig: () -> Unit,
    onUpdateVerboseLogging: (Boolean) -> Unit,
    onUpdateRenderBackend: (RenderBackendMode) -> Unit,
    onUpdateToneMapping: (ToneMappingAlgorithm) -> Unit,
    onUpdateInverseToneMapping: (Boolean) -> Unit,
    onResetExperimentalRendering: () -> Unit,
    onHideDebugMenu: () -> Unit,
    modifier: Modifier = Modifier,
    mpvConfOverriddenKeys: Set<String> = emptySet(),
) {
    val activeVideoMpvKeys = remember(mpvConfOverriddenKeys) {
        mpvConfOverriddenKeys.filter { it in MpvConfig.VIDEO_UI_KEYS }.sorted()
    }
    var showToneMappingSheet by remember { mutableStateOf(false) }

    val toneAlgorithms = listOf(
        ToneMappingAlgorithm.AUTO,
        ToneMappingAlgorithm.SPLINE,
        ToneMappingAlgorithm.BT_2390,
        ToneMappingAlgorithm.BT_2446A,
    )
    val hasExperimentalChanges = settings.renderBackendMode != RenderBackendMode.GPU ||
        settings.toneMapping != ToneMappingAlgorithm.AUTO ||
        settings.inverseToneMapping

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_debug_menu_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            if (activeVideoMpvKeys.isNotEmpty()) {
                item {
                    GyroMpvConfBanner(
                        overriddenKeys = activeVideoMpvKeys,
                        subtitle = stringResource(R.string.mpv_config_banner_settings_hint),
                        onClick = onNavigateToMpvConfig,
                    )
                }
            }

            // 1. 排障与日志（只读观测优先）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_debug_menu_section_observe))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_diagnostics),
                            icon = GyroIcons.Help,
                            onClick = onNavigateToDiagnostics,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.diagnostics_verbose_title),
                            subtitle = stringResource(R.string.diagnostics_verbose_subtitle),
                            checked = settings.verboseLogging,
                            onCheckedChange = onUpdateVerboseLogging,
                        )
                    }
                }
            }

            // 2. 实验性渲染旋钮（A/B 对比，附一键重置）
            item {
                val selectedBackend = settings.renderBackendMode
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_debug_menu_section_experimental))
                    GyroSettingsGroup {
                        GyroSectionHeader(
                            title = stringResource(R.string.settings_engine_render_backend),
                            horizontalPadding = GyroDimens.ContentInset,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.settings_engine_render_backend_gpu),
                                stringResource(R.string.settings_engine_render_backend_gpu_next),
                            ),
                            selectedIndex = if (selectedBackend == RenderBackendMode.GPU_NEXT) 1 else 0,
                            onSelect = { idx ->
                                onUpdateRenderBackend(
                                    if (idx == 1) RenderBackendMode.GPU_NEXT else RenderBackendMode.GPU,
                                )
                            },
                            modifier = Modifier.padding(
                                start = GyroDimens.ContentInset,
                                end = GyroDimens.ContentInset,
                                top = 6.dp,
                                bottom = 6.dp,
                            ),
                        )
                        Text(
                            text = stringResource(
                                when (selectedBackend) {
                                    RenderBackendMode.GPU -> R.string.settings_engine_render_backend_gpu_desc
                                    RenderBackendMode.GPU_NEXT ->
                                        R.string.settings_engine_render_backend_gpu_next_desc
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = GyroColors.TextSecondary,
                            modifier = Modifier.padding(
                                start = 16.dp,
                                end = 16.dp,
                                bottom = 12.dp,
                            ),
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.stats_tone_mapping),
                            value = toneMappingTitle(settings.toneMapping),
                            valueHighlighted = settings.toneMapping != ToneMappingAlgorithm.AUTO,
                            icon = GyroIcons.ColorTone,
                            onClick = { showToneMappingSheet = true },
                        )
                        if (selectedBackend != RenderBackendMode.GPU) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroSwitchRow(
                                title = stringResource(R.string.settings_inverse_tone_mapping),
                                subtitle = stringResource(R.string.settings_inverse_tone_mapping_desc),
                                checked = settings.inverseToneMapping,
                                onCheckedChange = onUpdateInverseToneMapping,
                            )
                        }
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroActionRow(
                            title = stringResource(R.string.settings_debug_menu_reset_experimental),
                            subtitle = stringResource(R.string.settings_debug_menu_reset_experimental_desc),
                            icon = GyroIcons.Refresh,
                            enabled = hasExperimentalChanges,
                            onClick = onResetExperimentalRendering,
                        )
                    }
                }
            }

            // 3. mpv 外壳直通与开关
            item {
                val mpvConfSummary = if (mpvConfOverriddenKeys.isNotEmpty()) {
                    stringResource(R.string.settings_mpv_conf_active_fmt, mpvConfOverriddenKeys.size)
                } else {
                    ""
                }
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_debug_menu_section_mpv))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_mpv_conf),
                            icon = GyroIcons.Tune,
                            value = mpvConfSummary,
                            valueHighlighted = mpvConfOverriddenKeys.isNotEmpty(),
                            onClick = onNavigateToMpvConfig,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroActionRow(
                            title = stringResource(R.string.settings_debug_menu_hide),
                            subtitle = stringResource(R.string.settings_debug_menu_hide_desc),
                            icon = GyroIcons.VisibilityOff,
                            onClick = onHideDebugMenu,
                        )
                    }
                }
            }
        }
    }

    if (showToneMappingSheet) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.stats_tone_mapping),
            options = toneAlgorithms.map { algorithm ->
                GyroOptionItem(
                    title = toneMappingTitle(algorithm),
                    subtitle = toneMappingDesc(algorithm),
                    selected = algorithm == settings.toneMapping,
                )
            },
            onSelect = { idx ->
                toneAlgorithms.getOrNull(idx)?.let(onUpdateToneMapping)
                showToneMappingSheet = false
            },
            onDismiss = { showToneMappingSheet = false },
        )
    }
}

@Composable
private fun toneMappingTitle(algorithm: ToneMappingAlgorithm): String = when (algorithm) {
    ToneMappingAlgorithm.AUTO -> stringResource(R.string.tone_map_auto)
    ToneMappingAlgorithm.SPLINE -> stringResource(R.string.tone_map_spline)
    ToneMappingAlgorithm.BT_2390 -> stringResource(R.string.tone_map_bt2390)
    ToneMappingAlgorithm.BT_2446A -> stringResource(R.string.tone_map_bt2446a)
}

@Composable
private fun toneMappingDesc(algorithm: ToneMappingAlgorithm): String = when (algorithm) {
    ToneMappingAlgorithm.AUTO -> stringResource(R.string.tone_map_auto_desc)
    ToneMappingAlgorithm.SPLINE -> stringResource(R.string.tone_map_spline_desc)
    ToneMappingAlgorithm.BT_2390 -> stringResource(R.string.tone_map_bt2390_desc)
    ToneMappingAlgorithm.BT_2446A -> stringResource(R.string.tone_map_bt2446a_desc)
}
