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
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.ui.component.settings.HwdecSelectorControl
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.UserSettings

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
        onUpdateAmbientMode = { viewModel.setAmbientMode(it) },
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
    modifier: Modifier = Modifier,
    onUpdateAmbientMode: (Boolean) -> Unit = {},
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
            // 1. Default decoder (segmented picker + tap explainer bubble)
            item {
                Column {
                    GyroSectionHeader(
                        title = stringResource(R.string.settings_default_hwdec),
                        infoTooltip = stringResource(R.string.tooltip_hwdec),
                    )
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

            // 2. HDR output (Auto / SDR; experimental mapping and backend switches moved to the debug menu)
            item {
                val isSdr = settings.hdrOutput == HdrOutputMode.SDR
                Column {
                    GyroSectionHeader(
                        title = stringResource(R.string.settings_hdr_output),
                        infoTooltip = stringResource(R.string.tooltip_hdr_output),
                    )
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

            // 3. Render quality presets (interpolation / debanding / deinterlacing are per-source live tuning; they stay in the player sheet only)
            item {
                val highQualityActive = settings.highQualityRendering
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
                                onUpdateHighQuality(idx == 1)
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

            // 4. Ambience mode
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.video_ambient_mode))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.video_ambient_mode),
                            subtitle = stringResource(R.string.video_ambient_mode_desc),
                            icon = GyroIcons.AutoAwesome,
                            checked = settings.ambientMode,
                            onCheckedChange = onUpdateAmbientMode,
                        )
                    }
                }
            }
        }
    }
}
