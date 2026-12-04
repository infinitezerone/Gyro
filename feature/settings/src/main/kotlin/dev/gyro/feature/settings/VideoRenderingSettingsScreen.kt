package dev.gyro.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.DebandSelectorControl
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroExpandableSection
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.HwdecSelectorControl
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.GamutMappingMode
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale

@Composable
fun VideoRenderingSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToMpvConfig: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    val isHardwareDecodeWedged = settings.hardwareDecodeWedgedOn.isNotBlank() &&
        settings.hardwareDecodeWedgedOn == Build.FINGERPRINT
    VideoRenderingSettingsContent(
        settings = settings,
        onBack = onBack,
        onUpdateHwdec = { viewModel.setDefaultHwdec(it) },
        onUpdateHdrOutput = { viewModel.setHdrOutputMode(it) },
        onUpdateHighQuality = { viewModel.setHighQualityRendering(it) },
        onUpdateVideoScale = { viewModel.setVideoScale(it) },
        onUpdateToneMapping = { viewModel.setToneMappingAlgorithm(it) },
        onUpdateGamutMapping = { viewModel.setGamutMappingMode(it) },
        onUpdateInverseToneMapping = { viewModel.setInverseToneMapping(it) },
        onUpdateInterpolation = { viewModel.setInterpolation(it) },
        onUpdateDeband = { viewModel.setDebandStrength(it) },
        onUpdateRenderBackend = { viewModel.setRenderBackend(it) },
        isHardwareDecodeWedged = isHardwareDecodeWedged,
        onClearHardwareDecodeWedged = { viewModel.clearHardwareDecodeWedged() },
        mpvConfOverriddenKeys = mpvConfOverriddenKeys,
        onNavigateToMpvConfig = onNavigateToMpvConfig,
        modifier = modifier,
    )
}

@Composable
fun VideoRenderingSettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateHwdec: (HwdecMode) -> Unit,
    onUpdateHdrOutput: (HdrOutputMode) -> Unit,
    onUpdateHighQuality: (Boolean) -> Unit,
    onUpdateVideoScale: (VideoScale) -> Unit,
    onUpdateToneMapping: (ToneMappingAlgorithm) -> Unit,
    onUpdateGamutMapping: (GamutMappingMode) -> Unit = {},
    onUpdateInverseToneMapping: (Boolean) -> Unit = {},
    onUpdateInterpolation: (Boolean) -> Unit,
    onUpdateDeband: (DebandStrength) -> Unit = {},
    onUpdateRenderBackend: (RenderBackendMode) -> Unit = {},
    isHardwareDecodeWedged: Boolean = false,
    onClearHardwareDecodeWedged: () -> Unit = {},
    mpvConfOverriddenKeys: Set<String> = emptySet(),
    onNavigateToMpvConfig: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    val activeVideoMpvKeys = remember(mpvConfOverriddenKeys) {
        mpvConfOverriddenKeys.filter { it in MpvConfig.VIDEO_UI_KEYS }.sorted()
    }

    val scaleOptions = listOf(VideoScale.BILINEAR, VideoScale.LANCZOS, VideoScale.SPLINE36)
    val toneAlgorithms = listOf(
        ToneMappingAlgorithm.AUTO,
        ToneMappingAlgorithm.SPLINE,
        ToneMappingAlgorithm.BT_2390,
        ToneMappingAlgorithm.BT_2446A,
    )
    val gamutModes = listOf(
        GamutMappingMode.AUTO,
        GamutMappingMode.PERCEPTUAL,
        GamutMappingMode.RELATIVE,
        GamutMappingMode.CLIP,
    )

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_rendering_entry_title),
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
            // 1. 默认解码器（分段直选）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_default_hwdec))
                    GyroSettingsGroup {
                        HwdecSelectorControl(
                            selectedMode = settings.defaultHwdecMode,
                            onSelectMode = onUpdateHwdec,
                            modifier = Modifier.padding(
                                horizontal = GyroDimens.ContentInset,
                                vertical = 12.dp,
                            ),
                        )
                        if (isHardwareDecodeWedged) {
                            GyroGroupDivider()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_hwdec_wedged_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = GyroColors.Error,
                                )
                                Text(
                                    text = stringResource(R.string.settings_hwdec_wedged_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = GyroColors.TextSecondary,
                                )
                                GyroButton(
                                    text = stringResource(R.string.settings_hwdec_wedged_reset),
                                    onClick = onClearHardwareDecodeWedged,
                                    style = GyroButtonStyle.Outlined,
                                )
                            }
                        }
                    }
                }
            }

            // 2. HDR 显示
            item {
                val isSdr = settings.hdrOutput == HdrOutputMode.SDR
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_hdr_output))
                    GyroSettingsGroup {
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.settings_hdr_output_auto),
                                stringResource(R.string.settings_hdr_output_sdr),
                            ),
                            selectedIndex = if (isSdr) 1 else 0,
                            onSelect = { idx ->
                                onUpdateHdrOutput(if (idx == 1) HdrOutputMode.SDR else HdrOutputMode.AUTO)
                            },
                            modifier = Modifier.padding(
                                horizontal = GyroDimens.ContentInset,
                                vertical = 12.dp,
                            ),
                        )
                    }
                }
            }

            // 2.5 渲染后端 (gpu / gpu-next)
            item {
                val selectedBackend = settings.renderBackendMode
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_engine_render_backend))
                    GyroSettingsGroup {
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.settings_engine_render_backend_gpu),
                                stringResource(R.string.settings_engine_render_backend_gpu_next),
                                stringResource(R.string.settings_engine_render_backend_auto),
                            ),
                            selectedIndex = when (selectedBackend) {
                                RenderBackendMode.GPU -> 0
                                RenderBackendMode.GPU_NEXT -> 1
                                RenderBackendMode.AUTO -> 2
                            },
                            onSelect = { idx ->
                                onUpdateRenderBackend(
                                    when (idx) {
                                        0 -> RenderBackendMode.GPU
                                        1 -> RenderBackendMode.GPU_NEXT
                                        else -> RenderBackendMode.AUTO
                                    }
                                )
                            },
                            modifier = Modifier.padding(
                                start = GyroDimens.ContentInset,
                                end = GyroDimens.ContentInset,
                                top = 12.dp,
                                bottom = 6.dp,
                            ),
                        )
                        Text(
                            text = stringResource(
                                when (selectedBackend) {
                                    RenderBackendMode.GPU -> R.string.settings_engine_render_backend_gpu_desc
                                    RenderBackendMode.GPU_NEXT ->
                                        R.string.settings_engine_render_backend_gpu_next_desc
                                    RenderBackendMode.AUTO -> R.string.settings_engine_render_backend_auto_desc
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = GyroColors.TextSecondary,
                            modifier = Modifier.padding(
                                start = 16.dp,
                                end = 16.dp,
                                bottom = 12.dp,
                            ),
                        )
                    }
                }
            }

            // 3. 画质渲染（高质量渲染开关 + 高级渲染折叠组）
            item {
                val scaleShort = videoScaleShortLabel(settings.videoScalePreset)
                val toneShort = toneMappingShortLabel(settings.toneMapping)
                val gamutShort = gamutMappingShortLabel(settings.gamutMapping)
                val advancedModified = settings.videoScalePreset != VideoScale.BILINEAR ||
                    settings.toneMapping != ToneMappingAlgorithm.AUTO ||
                    settings.gamutMapping != GamutMappingMode.AUTO ||
                    settings.inverseToneMapping ||
                    settings.interpolation ||
                    settings.deband
                val advancedSummary = if (!advancedModified) {
                    stringResource(R.string.sheet_status_default)
                } else {
                    buildList {
                        if (settings.videoScalePreset != VideoScale.BILINEAR) add(scaleShort)
                        if (settings.toneMapping != ToneMappingAlgorithm.AUTO) add(toneShort)
                        if (settings.gamutMapping != GamutMappingMode.AUTO) add(gamutShort)
                        if (settings.inverseToneMapping) add("ITM")
                        if (settings.interpolation) add(stringResource(R.string.settings_interpolation))
                        if (settings.debandStrengthLevel.enabled) add(stringResource(R.string.settings_deband))
                    }.joinToString(" · ")
                }

                GyroSettingsGroup {
                    GyroSwitchRow(
                        title = stringResource(R.string.settings_high_quality_rendering),
                        checked = settings.highQualityRendering,
                        onCheckedChange = onUpdateHighQuality,
                    )
                    GyroGroupDivider()
                    GyroExpandableSection(
                        title = stringResource(R.string.settings_advanced_rendering),
                        icon = GyroIcons.AutoAwesome,
                        summary = advancedSummary,
                        summaryHighlighted = advancedModified,
                        expanded = advancedExpanded,
                        onToggle = { advancedExpanded = !advancedExpanded },
                    ) {
                        GyroSectionHeader(
                            title = stringResource(R.string.settings_video_scale),
                            horizontalPadding = GyroDimens.ContentInset,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        GyroSegmentedControl(
                            options = listOf("Bilinear", "Lanczos", "Spline36"),
                            selectedIndex = scaleOptions.indexOf(settings.videoScalePreset).coerceAtLeast(0),
                            onSelect = { idx -> onUpdateVideoScale(scaleOptions[idx]) },
                            modifier = Modifier.padding(
                                horizontal = GyroDimens.ContentInset,
                                vertical = 6.dp,
                            ),
                        )
                        GyroGroupDivider()
                        GyroSectionHeader(
                            title = stringResource(R.string.stats_tone_mapping),
                            horizontalPadding = GyroDimens.ContentInset,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.tone_map_auto),
                                stringResource(R.string.tone_map_spline),
                                stringResource(R.string.tone_map_bt2390),
                                stringResource(R.string.tone_map_bt2446a),
                            ),
                            selectedIndex = toneAlgorithms.indexOf(settings.toneMapping).coerceAtLeast(0),
                            onSelect = { idx -> onUpdateToneMapping(toneAlgorithms[idx]) },
                            modifier = Modifier.padding(
                                horizontal = GyroDimens.ContentInset,
                                vertical = 6.dp,
                            ),
                        )
                        GyroGroupDivider()
                        GyroSectionHeader(
                            title = stringResource(R.string.settings_gamut_mapping),
                            horizontalPadding = GyroDimens.ContentInset,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.gamut_map_auto),
                                stringResource(R.string.gamut_map_perceptual),
                                stringResource(R.string.gamut_map_relative),
                                stringResource(R.string.gamut_map_clip),
                            ),
                            selectedIndex = gamutModes.indexOf(settings.gamutMapping).coerceAtLeast(0),
                            onSelect = { idx -> onUpdateGamutMapping(gamutModes[idx]) },
                            modifier = Modifier.padding(
                                horizontal = GyroDimens.ContentInset,
                                vertical = 6.dp,
                            ),
                        )
                        GyroGroupDivider()
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_inverse_tone_mapping),
                            subtitle = stringResource(R.string.settings_inverse_tone_mapping_desc),
                            checked = settings.inverseToneMapping,
                            onCheckedChange = onUpdateInverseToneMapping,
                        )
                        GyroGroupDivider()
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_interpolation),
                            checked = settings.interpolation,
                            onCheckedChange = onUpdateInterpolation,
                        )
                        GyroGroupDivider()
                        GyroSectionHeader(
                            title = stringResource(R.string.settings_deband),
                            horizontalPadding = GyroDimens.ContentInset,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        DebandSelectorControl(
                            selectedStrength = settings.debandStrengthLevel,
                            onSelectStrength = onUpdateDeband,
                            modifier = Modifier.padding(
                                start = GyroDimens.ContentInset,
                                end = GyroDimens.ContentInset,
                                top = 6.dp,
                                bottom = 10.dp,
                            ),
                        )
                    }
                }
            }
        }
    }
}

private fun videoScaleShortLabel(scale: VideoScale): String = when (scale) {
    VideoScale.BILINEAR -> "Bilinear"
    VideoScale.LANCZOS -> "Lanczos"
    VideoScale.SPLINE36 -> "Spline36"
}

@Composable
private fun toneMappingShortLabel(algorithm: ToneMappingAlgorithm): String = when (algorithm) {
    ToneMappingAlgorithm.AUTO -> stringResource(R.string.tone_map_auto)
    ToneMappingAlgorithm.SPLINE -> stringResource(R.string.tone_map_spline)
    ToneMappingAlgorithm.BT_2390 -> stringResource(R.string.tone_map_bt2390)
    ToneMappingAlgorithm.BT_2446A -> stringResource(R.string.tone_map_bt2446a)
}

@Composable
private fun gamutMappingShortLabel(mode: GamutMappingMode): String = when (mode) {
    GamutMappingMode.AUTO -> stringResource(R.string.gamut_map_auto)
    GamutMappingMode.PERCEPTUAL -> stringResource(R.string.gamut_map_perceptual)
    GamutMappingMode.RELATIVE -> stringResource(R.string.gamut_map_relative)
    GamutMappingMode.CLIP -> stringResource(R.string.gamut_map_clip)
}
