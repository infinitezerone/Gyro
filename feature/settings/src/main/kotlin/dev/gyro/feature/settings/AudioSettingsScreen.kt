package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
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
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.EqualizerControlSection
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.UserSettings

@Composable
fun AudioSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    AudioSettingsContent(
        settings = settings,
        onBack = onBack,
        onUpdatePreferredAudioLanguages = viewModel::setPreferredAudioLanguages,
        onUpdateNightMode = viewModel::setNightMode,
        onUpdateStereoDownmix = viewModel::setStereoDownmix,
        onUpdateAudioPassthrough = viewModel::setAudioPassthrough,
        onUpdateEqualizerGains = viewModel::setEqualizerGains,
        modifier = modifier,
    )
}

@Composable
fun AudioSettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdatePreferredAudioLanguages: (String) -> Unit,
    onUpdateNightMode: (Boolean) -> Unit,
    onUpdateAudioPassthrough: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onUpdateStereoDownmix: (Boolean) -> Unit = {},
    onUpdateEqualizerGains: (List<Double>) -> Unit = {},
) {
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showCustomDialog by remember { mutableStateOf(false) }
    var previewEqGains by remember(settings.equalizerGains) {
        mutableStateOf(settings.equalizerGains)
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_audio_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            item {
                GyroSettingsGroup {
                    GyroNavigationRow(
                        title = stringResource(R.string.settings_preferred_audio_lang),
                        value = languageDisplayLabel(settings.preferredAudioLanguages),
                        valueHighlighted = settings.preferredAudioLanguages.isNotBlank(),
                        icon = GyroIcons.AudioTrack,
                        onClick = { showLanguageSheet = true },
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroSwitchRow(
                        title = stringResource(R.string.audio_loudness_leveling),
                        icon = GyroIcons.GraphicEq,
                        checked = settings.nightMode,
                        onCheckedChange = onUpdateNightMode,
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroSwitchRow(
                        title = stringResource(R.string.hub_stereo_downmix),
                        icon = GyroIcons.VolumeHigh,
                        checked = settings.stereoDownmix,
                        onCheckedChange = onUpdateStereoDownmix,
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroSwitchRow(
                        title = stringResource(R.string.hub_audio_passthrough),
                        icon = GyroIcons.Headphones,
                        checked = settings.audioPassthrough,
                        onCheckedChange = onUpdateAudioPassthrough,
                    )
                }
            }
            item {
                GyroSettingsGroup {
                    EqualizerControlSection(
                        gainsDb = previewEqGains,
                        onPreviewGains = { previewEqGains = it },
                        onCommitGains = { gains ->
                            previewEqGains = gains
                            onUpdateEqualizerGains(gains)
                        },
                    )
                }
            }
        }
    }

    if (showLanguageSheet) {
        LanguagePickerBottomSheet(
            title = stringResource(R.string.settings_preferred_audio_lang),
            currentValue = settings.preferredAudioLanguages,
            onSelectPreset = onUpdatePreferredAudioLanguages,
            onRequestCustom = { showCustomDialog = true },
            onDismiss = { showLanguageSheet = false },
        )
    }

    if (showCustomDialog) {
        CustomLanguageDialog(
            title = stringResource(R.string.settings_preferred_audio_lang),
            initialValue = settings.preferredAudioLanguages,
            onConfirm = { cleaned ->
                onUpdatePreferredAudioLanguages(cleaned)
                showCustomDialog = false
            },
            onDismiss = { showCustomDialog = false },
        )
    }
}
