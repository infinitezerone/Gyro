package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.settings.AudioNormalizeDownmixSwitchRow
import dev.gyro.core.ui.component.settings.AudioPassthroughSwitchRow
import dev.gyro.core.ui.component.settings.DialogueBoostSwitchRow
import dev.gyro.core.ui.component.settings.HeadphoneCrossfeedSwitchRow
import dev.gyro.core.ui.component.settings.rememberAudioPassthroughSubtitle
import dev.gyro.core.ui.component.settings.EqualizerControlSection
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.ui.component.settings.LoudnessLevelingSwitchRow
import dev.gyro.core.ui.component.settings.StereoDownmixSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.SettingScope
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerAudioSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.common.DelayCalibrationBlock
import dev.gyro.feature.player.component.sheet.common.EmptyTrackNotice
import dev.gyro.feature.player.component.sheet.common.InlineScopeSubHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing
import dev.gyro.feature.player.component.sheet.common.displayLabel
import kotlin.math.abs
import kotlin.math.round

/** Single scope contract shared by audio settings sections, badges, and contract tests. */
internal enum class AudioSettingItem(val scope: SettingScope) {
    AUDIO_TRACK(SettingScope.FILE),
    SOFTWARE_VOLUME(SettingScope.FILE),
    AUDIO_EFFECTS(SettingScope.GLOBAL),
    AUDIO_DELAY(SettingScope.FILE),
    AUDIO_OUTPUT(SettingScope.GLOBAL),
}

/** 'Sound' subpage: lays out all audio settings under section headers (audio track, volume boost, effects and equalizer, sync and output). */
@Composable
internal fun AudioSettingsPanelContent(
    state: PlayerAudioSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val activeAudioMpvKeys = remember(state.mpvConfOverriddenKeys) {
        state.mpvConfOverriddenKeys
            .map { it.trim().lowercase() }
            .filter { it in MpvConfig.AUDIO_UI_KEYS }
            .sorted()
    }

    val softwareAudioEnabled = !state.audioPassthrough

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        if (activeAudioMpvKeys.isNotEmpty()) {
            GyroMpvConfBanner(
                overriddenKeys = activeAudioMpvKeys,
                subtitle = stringResource(R.string.mpv_config_banner_player_hint),
            )
        }
        AudioTracksSection(state = state, callbacks = callbacks)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (softwareAudioEnabled) 1f else 0.42f)
                .then(
                    if (!softwareAudioEnabled) {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            SoftwareVolumeCard(state = state, callbacks = callbacks)
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(
                title = stringResource(R.string.sheet_section_audio_effects),
                scopeLabel = AudioSettingItem.AUDIO_EFFECTS.scope.displayLabel(),
            )
            GyroSettingsGroup {
                LoudnessLevelingSwitchRow(
                    checked = state.nightMode,
                    onCheckedChange = callbacks.onSetNightMode,
                    enabled = softwareAudioEnabled,
                )

                GyroGroupDivider()

                DialogueBoostSwitchRow(
                    checked = state.dialogueBoost,
                    onCheckedChange = callbacks.onSetDialogueBoost,
                    enabled = softwareAudioEnabled,
                )

                GyroGroupDivider()

                HeadphoneCrossfeedSwitchRow(
                    checked = state.headphoneCrossfeed,
                    onCheckedChange = callbacks.onSetHeadphoneCrossfeed,
                    enabled = softwareAudioEnabled && state.audioChannelMode == AudioChannelMode.STEREO,
                )

                GyroGroupDivider()

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (softwareAudioEnabled) 1f else 0.42f)
                        .then(
                            if (!softwareAudioEnabled) {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    EqualizerControlSection(
                        gainsDb = state.eqGainsDb,
                        onPreviewGains = callbacks.onPreviewEqualizerGains,
                        onCommitGains = callbacks.onSetEqualizerGains,
                    )
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(
                title = stringResource(R.string.sheet_section_audio_sync_output),
            )
            GyroSettingsGroup {
                DelayCalibrationBlock(
                    label = "${stringResource(R.string.sync_audio_delay)} · ${AudioSettingItem.AUDIO_DELAY.scope.displayLabel()}",
                    currentSec = state.audioDelaySec,
                    baselineSec = state.audioDelayBaselineSec,
                    onValueChange = callbacks.onSetAudioDelay,
                )
                GyroGroupDivider()
                InlineScopeSubHeader(
                    title = stringResource(R.string.sheet_section_audio_output),
                    scope = AudioSettingItem.AUDIO_OUTPUT.scope,
                )
                ChannelModeRow(
                    selectedMode = state.audioChannelMode,
                    onSelectMode = callbacks.onSetAudioChannelMode,
                    enabled = softwareAudioEnabled,
                )
                GyroGroupDivider()
                StereoDownmixSwitchRow(
                    checked = state.stereoDownmix,
                    onCheckedChange = callbacks.onSetStereoDownmix,
                    enabled = softwareAudioEnabled,
                )
                GyroGroupDivider()
                AudioNormalizeDownmixSwitchRow(
                    checked = state.audioNormalizeDownmix,
                    onCheckedChange = callbacks.onSetAudioNormalizeDownmix,
                    enabled = softwareAudioEnabled,
                )
                GyroGroupDivider()
                val passthroughSubtitle = rememberAudioPassthroughSubtitle(
                    enabled = state.audioPassthrough,
                    status = state.passthroughStatus,
                )
                AudioPassthroughSwitchRow(
                    checked = state.audioPassthrough,
                    subtitle = passthroughSubtitle,
                    onCheckedChange = callbacks.onToggleAudioPassthrough,
                )
            }
        }
    }
}

@Composable
private fun ChannelModeRow(
    selectedMode: AudioChannelMode,
    onSelectMode: (AudioChannelMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val modes = AudioChannelMode.entries
    val labels = listOf(
        stringResource(R.string.audio_channel_stereo),
        stringResource(R.string.audio_channel_mono),
        stringResource(R.string.audio_channel_left),
        stringResource(R.string.audio_channel_right),
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.audio_channel_mode),
            style = GyroTypography.Subtitle,
            color = if (enabled) GyroColors.TextSecondary else GyroColors.TextSecondary.copy(alpha = 0.42f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        GyroSegmentedControl(
            options = labels,
            selectedIndex = modes.indexOf(selectedMode).coerceAtLeast(0),
            onSelect = { idx -> onSelectMode(modes[idx]) },
            enabled = enabled,
        )
    }
}

@Composable
private fun AudioTracksSection(
    state: PlayerAudioSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = stringResource(R.string.settings_audio_track),
            scopeLabel = AudioSettingItem.AUDIO_TRACK.scope.displayLabel(),
        )
        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.track_add_external_audio),
                icon = GyroIcons.Add,
                onClick = callbacks.onAddExternalAudio,
            )

            GyroGroupDivider()

            if (state.audioTracks.isEmpty()) {
                EmptyTrackNotice(stringResource(R.string.track_none_audio))
            } else {
                state.audioTracks.forEachIndexed { index, track ->
                    if (index > 0) GyroGroupDivider()
                    val trackSubtitle = listOfNotNull(
                        track.lang?.uppercase(),
                        track.demuxDurationSec?.let { formatDuration((it * 1000.0).toLong()) },
                    ).joinToString(" · ").takeIf { it.isNotBlank() }
                    GyroRadioRow(
                        title = track.title ?: stringResource(R.string.track_audio_index_fmt, track.id),
                        subtitle = trackSubtitle,
                        selected = track.isSelected,
                        onClick = { callbacks.onSelectTrack(TrackType.AUDIO, track.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SoftwareVolumeCard(
    state: PlayerAudioSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val roundedVolume = round(state.softwareVolume).toInt()
    val baselineVolume = round(state.softwareVolumeBaseline).toInt()
    val isBoosted = roundedVolume != baselineVolume

    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = stringResource(R.string.settings_audio_boost),
            scopeLabel = AudioSettingItem.SOFTWARE_VOLUME.scope.displayLabel(),
            actionLabel = stringResource(R.string.action_reset),
            onActionClick = callbacks.onResetSoftwareGain,
            actionEnabled = isBoosted,
        )
        GyroSettingsGroup {
            val volumePresets = listOf(100.0 to "100%", 125.0 to "125%", 150.0 to "150%", 200.0 to "200%")
            GyroSegmentedControl(
                options = volumePresets.map { it.second },
                selectedIndex = volumePresets.indexOfFirst { (v, _) -> abs(state.softwareVolume - v) < 2.0 },
                onSelect = { idx -> callbacks.onSetSoftwareVolume(volumePresets[idx].first) },
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset, vertical = 8.dp),
            )

            AnimatedVisibility(
                visible = roundedVolume > 100,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                GyroFineTuneSliderRow(
                    label = stringResource(R.string.audio_boost_levels),
                    valueText = "$roundedVolume%",
                    value = state.softwareVolume.toFloat(),
                    valueRange = 100f..200f,
                    step = 5f,
                    snapValue = state.softwareVolumeBaseline.toFloat().coerceIn(100f, 200f),
                    snapThreshold = 3f,
                    isModified = isBoosted,
                    onValueChange = { raw ->
                        callbacks.onSetSoftwareVolume(round(raw).toDouble().coerceIn(100.0, 200.0))
                    },
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
    }
}
