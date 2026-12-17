package dev.gyro.feature.settings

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
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.AudioNormalizeDownmixSwitchRow
import dev.gyro.core.designsystem.component.AudioPassthroughSwitchRow
import dev.gyro.core.designsystem.component.EqualizerControlSection
import dev.gyro.core.designsystem.component.rememberAudioPassthroughSubtitle
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LoudnessLevelingSwitchRow
import dev.gyro.core.designsystem.component.StereoDownmixSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.UserSettings

@Composable
fun AudioSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToMpvConfig: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val audioPassthroughStatus by viewModel.audioPassthroughStatus.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    AudioSettingsContent(
        settings = settings,
        audioPassthroughStatus = audioPassthroughStatus,
        onBack = onBack,
        onUpdatePreferredAudioLanguages = viewModel::setPreferredAudioLanguages,
        onUpdateNightMode = viewModel::setNightMode,
        onUpdateStereoDownmix = viewModel::setStereoDownmix,
        onUpdateAudioNormalizeDownmix = viewModel::setAudioNormalizeDownmix,
        onUpdateAudioPassthrough = viewModel::setAudioPassthrough,
        onUpdateEqualizerGains = viewModel::setEqualizerGains,
        mpvConfOverriddenKeys = mpvConfOverriddenKeys,
        onNavigateToMpvConfig = onNavigateToMpvConfig,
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
    audioPassthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(enabled = settings.audioPassthrough),
    onUpdateStereoDownmix: (Boolean) -> Unit = {},
    onUpdateAudioNormalizeDownmix: (Boolean) -> Unit = {},
    onUpdateEqualizerGains: (List<Double>) -> Unit = {},
    mpvConfOverriddenKeys: Set<String> = emptySet(),
    onNavigateToMpvConfig: () -> Unit = {},
) {
    var showCustomDialog by remember { mutableStateOf(false) }
    var previewEqGains by remember(settings.equalizerGains) {
        mutableStateOf(settings.equalizerGains)
    }
    val activeAudioMpvKeys = remember(mpvConfOverriddenKeys) {
        mpvConfOverriddenKeys.filter { it in MpvConfig.AUDIO_UI_KEYS }.sorted()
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
            if (activeAudioMpvKeys.isNotEmpty()) {
                item {
                    GyroMpvConfBanner(
                        overriddenKeys = activeAudioMpvKeys,
                        subtitle = stringResource(R.string.mpv_config_banner_settings_hint),
                        onClick = onNavigateToMpvConfig,
                    )
                }
            }
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_audio_preferences))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_preferred_audio_lang),
                            value = languageDisplayLabel(settings.preferredAudioLanguages),
                            valueHighlighted = settings.preferredAudioLanguages.isNotBlank(),
                            icon = GyroIcons.AudioTrack,
                            onClick = { showCustomDialog = true },
                        )
                    }
                }
            }
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_audio_processing))
                    GyroSettingsGroup {
                        LoudnessLevelingSwitchRow(
                            checked = settings.nightMode,
                            onCheckedChange = onUpdateNightMode,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        StereoDownmixSwitchRow(
                            checked = settings.stereoDownmix,
                            onCheckedChange = onUpdateStereoDownmix,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        AudioNormalizeDownmixSwitchRow(
                            checked = settings.audioNormalizeDownmix,
                            onCheckedChange = onUpdateAudioNormalizeDownmix,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        val passthroughSubtitle = rememberAudioPassthroughSubtitle(
                            enabled = settings.audioPassthrough,
                            status = audioPassthroughStatus,
                        )
                        AudioPassthroughSwitchRow(
                            checked = settings.audioPassthrough,
                            subtitle = passthroughSubtitle,
                            onCheckedChange = onUpdateAudioPassthrough,
                        )
                    }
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
