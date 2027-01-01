package dev.gyro.core.ui.component.settings

import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.EQUALIZER_BANDS
import dev.gyro.core.model.EQUALIZER_GAIN_LIMIT_DB
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.control.GyroVerticalSlider

/** 10-band equalizer preset curves shared by global audio settings and the player sheet. */
val GyroEqPresets: List<Pair<Int, List<Double>>> = listOf(
    // Frequency order matches EQUALIZER_BANDS: 31 / 62 / 125 / 250 / 500 / 1k / 2k / 4k / 8k / 16k
    R.string.audio_equalizer_flat to listOf(
        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
    ),
    R.string.eq_preset_vocal to listOf(
        -3.0, -2.5, -1.5, 0.0, 1.0, 2.5, 3.0, 2.0, 0.5, 0.0,
    ),
    R.string.eq_preset_bass to listOf(
        1.5, 3.5, 3.5, 1.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
    ),
    R.string.eq_preset_cinema to listOf(
        1.0, 2.5, 2.0, 0.0, -0.5, 1.0, 2.0, 1.5, 1.0, 0.5,
    ),
)

fun isEqualizerModified(gainsDb: List<Double>): Boolean =
    gainsDb.any { abs(it) >= 0.05 }

fun findMatchedEqPresetIndex(gainsDb: List<Double>): Int {
    if (gainsDb.isEmpty()) return 0
    return GyroEqPresets.indexOfFirst { (_, preset) ->
        preset.size == gainsDb.size &&
            preset.zip(gainsDb).all { (a, b) -> abs(a - b) < 0.05 }
    }
}

/** 10-band equalizer presets and vertical fader section shared by global settings and the player page. */
@Composable
fun EqualizerControlSection(
    gainsDb: List<Double>,
    onPreviewGains: (List<Double>) -> Unit,
    onCommitGains: (List<Double>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val eqModified = isEqualizerModified(gainsDb)
    val matchedPresetIndex = findMatchedEqPresetIndex(gainsDb)

    Column(modifier = modifier.fillMaxWidth()) {
        GyroSectionHeader(
            title = stringResource(R.string.audio_equalizer),
            actionLabel = stringResource(R.string.action_reset),
            onActionClick = { onCommitGains(List(EQUALIZER_BANDS.size) { 0.0 }) },
            actionEnabled = eqModified,
            horizontalPadding = GyroDimens.ContentInset,
            modifier = Modifier.padding(top = 8.dp),
        )

        GyroSegmentedControl(
            options = GyroEqPresets.map { (labelRes, _) -> stringResource(labelRes) },
            selectedIndex = matchedPresetIndex,
            onSelect = { idx -> onCommitGains(GyroEqPresets[idx].second) },
            modifier = Modifier.padding(horizontal = GyroDimens.ContentInset, vertical = 6.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            EQUALIZER_BANDS.forEachIndexed { index, band ->
                val gain = gainsDb.getOrElse(index) { 0.0 }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = formatEqGainShort(gain),
                        style = GyroTypography.Caption,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = if (abs(gain) >= 0.05) GyroColors.PrimaryLight else GyroColors.TextMuted,
                    )
                    GyroVerticalSlider(
                        value = gain.toFloat(),
                        valueRange = -EQUALIZER_GAIN_LIMIT_DB.toFloat()..EQUALIZER_GAIN_LIMIT_DB.toFloat(),
                        snapValue = 0f,
                        snapThreshold = 0.5f,
                        onValueChange = { raw ->
                            onPreviewGains(updatedEqGains(gainsDb, index, raw))
                        },
                        onValueChangeFinished = { raw ->
                            onCommitGains(updatedEqGains(gainsDb, index, raw))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = eqBandShortLabel(band),
                        style = GyroTypography.Caption,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = GyroColors.TextMuted,
                    )
                }
            }
        }
    }
}

private fun eqBandShortLabel(freq: Double): String =
    if (freq >= 1000.0) "${(freq / 1000).toInt()}k" else freq.toInt().toString()

private fun updatedEqGains(
    current: List<Double>,
    index: Int,
    rawGain: Float,
): List<Double> {
    val updated = current.toMutableList()
    while (updated.size <= index) updated.add(0.0)
    updated[index] = round(rawGain * 2.0) / 2.0
    return updated
}

private fun formatEqGainShort(gain: Double): String {
    if (abs(gain) < 0.05) return "0"
    val rounded = round(gain)
    return if (abs(gain - rounded) < 0.05) {
        "%+d".format(rounded.toInt())
    } else {
        String.format(Locale.US, "%+.1f", gain)
    }
}

@Composable
fun LoudnessLevelingSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    GyroSwitchRow(
        title = stringResource(R.string.audio_loudness_leveling),
        icon = GyroIcons.GraphicEq,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
    )
}

@Composable
fun DialogueBoostSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    GyroSwitchRow(
        title = stringResource(R.string.audio_dialogue_boost),
        subtitle = stringResource(R.string.audio_dialogue_boost_desc),
        icon = GyroIcons.AudioTrack,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
    )
}

@Composable
fun HeadphoneCrossfeedSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    GyroSwitchRow(
        title = stringResource(R.string.audio_headphone_crossfeed),
        subtitle = stringResource(R.string.audio_headphone_crossfeed_desc),
        icon = GyroIcons.Headphones,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
    )
}

@Composable
fun StereoDownmixSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    infoTooltip: String? = null,
    enabled: Boolean = true,
) {
    GyroSwitchRow(
        title = stringResource(R.string.hub_stereo_downmix),
        icon = GyroIcons.VolumeHigh,
        checked = checked,
        onCheckedChange = onCheckedChange,
        infoTooltip = infoTooltip,
        enabled = enabled,
        modifier = modifier,
    )
}

@Composable
fun AudioNormalizeDownmixSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    GyroSwitchRow(
        title = stringResource(R.string.audio_normalize_downmix),
        subtitle = stringResource(R.string.audio_normalize_downmix_desc),
        icon = GyroIcons.Tune,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
    )
}

@Composable
fun rememberAudioPassthroughSubtitle(
    enabled: Boolean,
    status: AudioPassthroughStatus,
): String? = when {
    !enabled -> null
    !status.isSupported -> {
        if (status.outputDeviceName.isNotBlank()) {
            stringResource(R.string.audio_passthrough_unsupported_device_pcm_fmt, status.outputDeviceName)
        } else {
            stringResource(R.string.audio_passthrough_unsupported_pcm)
        }
    }
    status.negotiatedCodecs.isNotEmpty() -> {
        val codecsLabel = status.negotiatedCodecs.joinToString(", ") { it.uppercase() }
        if (status.outputDeviceName.isNotBlank()) {
            stringResource(R.string.audio_passthrough_active_device_fmt, codecsLabel, status.outputDeviceName)
        } else {
            stringResource(R.string.audio_passthrough_active_fmt, codecsLabel)
        }
    }
    else -> null
}

@Composable
fun AudioPassthroughSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    infoTooltip: String? = null,
) {
    GyroSwitchRow(
        title = stringResource(R.string.hub_audio_passthrough),
        subtitle = subtitle,
        icon = GyroIcons.Headphones,
        checked = checked,
        onCheckedChange = onCheckedChange,
        infoTooltip = infoTooltip,
        modifier = modifier,
    )
}
