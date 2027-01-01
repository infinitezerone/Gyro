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
import dev.gyro.core.ui.component.settings.AudioPassthroughSwitchRow
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.ui.component.settings.StereoDownmixSwitchRow
import dev.gyro.core.ui.component.settings.rememberAudioPassthroughSubtitle
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.UserSettings

@Composable
fun AudioSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToMpvConfig: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val audioPassthroughStatus by viewModel.audioPassthroughStatus.collectAsStateWithLifecycle()
    val mpvConfOverriddenKeys by viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    AudioSettingsContent(
        settings = settings,
        audioPassthroughStatus = audioPassthroughStatus,
        onBack = onBack,
        onUpdatePreferredAudioLanguages = viewModel::setPreferredAudioLanguages,
        onUpdateStereoDownmix = viewModel::setStereoDownmix,
        onUpdateAudioPassthrough = viewModel::setAudioPassthrough,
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
    onUpdateAudioPassthrough: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    audioPassthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(enabled = settings.audioPassthrough),
    onUpdateStereoDownmix: (Boolean) -> Unit = {},
    mpvConfOverriddenKeys: Set<String> = emptySet(),
    onNavigateToMpvConfig: () -> Unit = {},
) {
    var showCustomDialog by remember { mutableStateOf(false) }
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
                            icon = GyroIcons.AudioTrack,
                            onClick = { showCustomDialog = true },
                        )
                    }
                }
            }
            // Output policy (EQ, night loudness leveling and downmix normalization are in-playback tuning; they stay in the player sheet only)
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_audio_processing))
                    GyroSettingsGroup {
                        StereoDownmixSwitchRow(
                            checked = settings.stereoDownmix,
                            onCheckedChange = onUpdateStereoDownmix,
                            infoTooltip = stringResource(R.string.tooltip_stereo_downmix),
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
                            infoTooltip = stringResource(R.string.tooltip_audio_passthrough),
                        )
                    }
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
