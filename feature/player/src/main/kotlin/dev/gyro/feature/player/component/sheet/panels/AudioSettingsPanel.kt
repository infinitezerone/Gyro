package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.AudioPassthroughSwitchRow
import dev.gyro.core.designsystem.component.EqualizerControlSection
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroEqPresets
import dev.gyro.core.designsystem.component.GyroExpandableSection
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.AudioNormalizeDownmixSwitchRow
import dev.gyro.core.designsystem.component.AudioPassthroughSwitchRow
import dev.gyro.core.designsystem.component.LoudnessLevelingSwitchRow
import dev.gyro.core.designsystem.component.StereoDownmixSwitchRow
import dev.gyro.core.designsystem.component.findMatchedEqPresetIndex
import dev.gyro.core.designsystem.component.isEqualizerModified
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.DelayCalibrationBlock
import dev.gyro.feature.player.component.sheet.common.EmptyTrackNotice
import dev.gyro.feature.player.component.sheet.common.formatDelayValue
import kotlin.math.abs
import kotlin.math.round

/**
 * 「声音」领域二级页：
 * - 首屏直控：音频轨道 + 音量软增益快捷分段（超 100% 时自动展开精细滑块）；
 * - 渐进折叠：音效与均衡器（响度均衡 + 预设 + 10 段竖向推子）、同步与输出（音频延迟 + 下混 + 透传）。
 */
@Composable
internal fun AudioSettingsPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val eqModified = isEqualizerModified(state.eqGainsDb)
    val matchedPresetIndex = findMatchedEqPresetIndex(state.eqGainsDb)
    val matchedPreset = if (matchedPresetIndex in GyroEqPresets.indices) {
        GyroEqPresets[matchedPresetIndex]
    } else {
        null
    }
    var effectsExpanded by rememberSaveable { mutableStateOf(false) }
    var syncOutputExpanded by rememberSaveable { mutableStateOf(false) }
    val activeAudioMpvKeys = remember(state.mpvConfOverriddenKeys) {
        state.mpvConfOverriddenKeys
            .map { it.trim().lowercase() }
            .filter { it in MpvConfig.AUDIO_UI_KEYS }
            .sorted()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activeAudioMpvKeys.isNotEmpty()) {
            GyroMpvConfBanner(
                overriddenKeys = activeAudioMpvKeys,
                subtitle = stringResource(R.string.mpv_config_banner_player_hint),
            )
        }
        AudioTracksSection(state = state, callbacks = callbacks)

        SoftwareVolumeCard(state = state, callbacks = callbacks)

        AudioEffectsCard(
            state = state,
            callbacks = callbacks,
            eqModified = eqModified,
            matchedPreset = matchedPreset,
            expanded = effectsExpanded,
            onToggleExpanded = { effectsExpanded = !effectsExpanded },
        )

        AudioSyncAndOutputCard(
            state = state,
            callbacks = callbacks,
            expanded = syncOutputExpanded,
            onToggleExpanded = { syncOutputExpanded = !syncOutputExpanded },
        )
    }
}

@Composable
private fun AudioTracksSection(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.settings_audio_track))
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
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val roundedVolume = round(state.softwareVolume).toInt()
    val isBoosted = roundedVolume != 100

    GyroSettingsGroup {
        GyroSectionHeader(
            title = stringResource(R.string.settings_audio_boost),
            actionLabel = stringResource(R.string.action_reset),
            onActionClick = { callbacks.onSetSoftwareVolume(100.0) },
            actionEnabled = isBoosted,
            horizontalPadding = 16.dp,
            modifier = Modifier.padding(top = 8.dp),
        )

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
                snapValue = 100f,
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

@Composable
private fun AudioEffectsCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    eqModified: Boolean,
    matchedPreset: Pair<Int, List<Double>>?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val eqLabel = when {
        matchedPreset != null -> stringResource(matchedPreset.first)
        eqModified -> stringResource(R.string.sheet_status_custom)
        else -> null
    }
    val summary = when {
        state.nightMode && eqModified && eqLabel != null ->
            "${stringResource(R.string.audio_loudness_leveling)} · $eqLabel"
        state.nightMode -> stringResource(R.string.audio_loudness_leveling)
        eqModified && eqLabel != null -> eqLabel
        else -> stringResource(R.string.sheet_status_default)
    }
    val highlighted = state.nightMode || eqModified

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.sheet_section_audio_effects),
            icon = GyroIcons.GraphicEq,
            summary = summary,
            summaryHighlighted = highlighted,
            expanded = expanded,
            onToggle = onToggleExpanded,
        ) {
            LoudnessLevelingSwitchRow(
                checked = state.nightMode,
                onCheckedChange = callbacks.onSetNightMode,
            )

            GyroGroupDivider()

            EqualizerControlSection(
                gainsDb = state.eqGainsDb,
                onPreviewGains = callbacks.onPreviewEqualizerGains,
                onCommitGains = callbacks.onSetEqualizerGains,
            )
        }
    }
}

@Composable
private fun AudioSyncAndOutputCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val delayModified = abs(state.audioDelaySec) >= 0.05
    val summaryParts = buildList {
        if (delayModified) add(formatDelayValue(state.audioDelaySec))
        if (state.stereoDownmix) add(stringResource(R.string.hub_stereo_downmix))
        if (state.audioNormalizeDownmix) add(stringResource(R.string.audio_normalize_downmix))
        if (state.audioPassthrough) add(stringResource(R.string.hub_audio_passthrough))
    }
    val summary = if (summaryParts.isEmpty()) {
        stringResource(R.string.delay_synced_label)
    } else {
        summaryParts.joinToString(" · ")
    }
    val highlighted = summaryParts.isNotEmpty()

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.sheet_section_audio_sync_output),
            icon = GyroIcons.Sync,
            summary = summary,
            summaryHighlighted = highlighted,
            expanded = expanded,
            onToggle = onToggleExpanded,
        ) {
            DelayCalibrationBlock(
                label = stringResource(R.string.sync_audio_delay),
                currentSec = state.audioDelaySec,
                onValueChange = callbacks.onSetAudioDelay,
            )
            GyroGroupDivider()
            StereoDownmixSwitchRow(
                checked = state.stereoDownmix,
                onCheckedChange = callbacks.onSetStereoDownmix,
            )
            GyroGroupDivider()
            AudioNormalizeDownmixSwitchRow(
                checked = state.audioNormalizeDownmix,
                onCheckedChange = callbacks.onSetAudioNormalizeDownmix,
            )
            GyroGroupDivider()
            AudioPassthroughSwitchRow(
                checked = state.audioPassthrough,
                onCheckedChange = callbacks.onToggleAudioPassthrough,
            )
        }
    }
}
