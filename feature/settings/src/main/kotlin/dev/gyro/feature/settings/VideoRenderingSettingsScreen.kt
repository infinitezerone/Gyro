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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.DebandSelectorControl
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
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
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale

@Composable
fun VideoRenderingSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToMpvConfig: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    VideoRenderingSettingsContent(
        settings = settings,
        onBack = onBack,
        onUpdateHwdec = { viewModel.setDefaultHwdec(it) },
        onUpdateHdrOutput = { viewModel.setHdrOutputMode(it) },
        onUpdateHighQuality = { viewModel.setHighQualityRendering(it) },
        onUpdateVideoScale = { viewModel.setVideoScale(it) },
        onUpdateInterpolation = { viewModel.setInterpolation(it) },
        onUpdateDeband = { viewModel.setDebandStrength(it) },
        onUpdateDeinterlace = { viewModel.setDeinterlace(it) },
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
    onUpdateInterpolation: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onUpdateDeband: (DebandStrength) -> Unit = {},
    onUpdateDeinterlace: (Boolean) -> Unit = {},
    mpvConfOverriddenKeys: Set<String> = emptySet(),
    onNavigateToMpvConfig: () -> Unit = {},
) {
    val activeVideoMpvKeys = remember(mpvConfOverriddenKeys) {
        mpvConfOverriddenKeys.filter { it in MpvConfig.VIDEO_UI_KEYS }.sorted()
    }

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
                    }
                }
            }

            // 2. HDR 输出（Auto / SDR；实验性映射与后端开关已迁入调试菜单）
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

            // 3. 渲染质量预设（合并原「高质量渲染」开关与底层缩放算法，避免语义重复）
            item {
                val highQualityActive = settings.highQualityRendering ||
                    settings.videoScalePreset != VideoScale.BILINEAR
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_rendering_quality_title))
                    GyroSettingsGroup {
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.settings_rendering_quality_standard),
                                stringResource(R.string.settings_rendering_quality_high),
                            ),
                            selectedIndex = if (highQualityActive) 1 else 0,
                            onSelect = { idx ->
                                val enableHigh = idx == 1
                                onUpdateHighQuality(enableHigh)
                                if (settings.videoScalePreset != VideoScale.BILINEAR) {
                                    onUpdateVideoScale(VideoScale.BILINEAR)
                                }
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
                                if (highQualityActive) {
                                    R.string.settings_rendering_quality_high_desc
                                } else {
                                    R.string.settings_rendering_quality_standard_desc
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

            // 4. 画面增强（常见可感知后处理）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_picture_processing_title))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_interpolation),
                            subtitle = stringResource(R.string.settings_interpolation_desc),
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
                        GyroGroupDivider()
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_deinterlace),
                            subtitle = stringResource(R.string.settings_deinterlace_desc),
                            checked = settings.deinterlace,
                            onCheckedChange = onUpdateDeinterlace,
                        )
                    }
                }
            }
        }
    }
}
