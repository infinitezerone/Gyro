package dev.gyro.core.ui.component.media

import android.content.Context
import android.content.res.Resources
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.HlsResolvedVariant
import java.util.Locale
import kotlin.math.round

@Composable
fun HlsQualityProbingSheet(
    subtitle: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.download_hls_quality_title),
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                color = GyroColors.Primary,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = stringResource(R.string.download_hls_probing),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
            )
        }
    }
}

@Composable
fun HlsQualityPickerSheet(
    variants: List<HlsResolvedVariant>,
    selectionKey: Any,
    onSelectVariant: (HlsResolvedVariant) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val collapsed = remember(variants) { collapseHlsDownloadVariants(variants) }
    val hasExtra = collapsed.size < variants.size
    var showAll by remember(selectionKey) { mutableStateOf(false) }
    val visibleVariants = if (showAll || !hasExtra) variants else collapsed
    val options = buildList {
        visibleVariants.forEach { resolved ->
            add(
                GyroOptionItem(
                    title = formatHlsVariantTitle(resolved, resources),
                    subtitle = formatHlsVariantSubtitle(resolved, context, resources),
                ),
            )
        }
        if (hasExtra) {
            add(
                GyroOptionItem(
                    title = if (showAll) {
                        resources.getString(R.string.download_hls_hide_extra_bitrates)
                    } else {
                        resources.getString(R.string.download_hls_show_all_bitrates_fmt, variants.size)
                    },
                ),
            )
        }
    }
    GyroBottomSheet(
        title = stringResource(R.string.download_hls_quality_title),
        subtitle = subtitle?.takeIf { it.isNotBlank() },
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            GyroSettingsGroup {
                options.forEachIndexed { index, option ->
                    if (index > 0) GyroGroupDivider()
                    GyroRadioRow(
                        title = option.title,
                        subtitle = option.subtitle,
                        selected = option.selected,
                        enabled = option.enabled,
                        onClick = {
                            if (hasExtra && index == visibleVariants.size) {
                                showAll = !showAll
                            } else {
                                visibleVariants.getOrNull(index)?.let(onSelectVariant)
                            }
                        },
                    )
                }
            }
        }
    }
}

private data class HlsVariantDedupKey(
    val resolution: String,
    val fps: Int?,
    val videoCodec: String?,
    val audioLabel: String?,
)

internal fun collapseHlsDownloadVariants(variants: List<HlsResolvedVariant>): List<HlsResolvedVariant> {
    val seen = mutableSetOf<HlsVariantDedupKey>()
    return buildList {
        for (item in variants) {
            val res = item.variant.resolutionLabel
            if (res == null) {
                add(item)
                continue
            }
            val fps = item.variant.frameRate?.takeIf { it > 0.0 }?.let { round(it).toInt() }
            val audio = item.audioLabel?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
            if (seen.add(HlsVariantDedupKey(res, fps, item.variant.videoCodecLabel, audio))) {
                add(item)
            }
        }
    }
}

private fun formatHlsVariantTitle(
    resolved: HlsResolvedVariant,
    resources: Resources,
): String {
    resolved.variant.resolutionLabel?.let { return it }
    return formatHlsBitrate(resolved.variant.effectiveBandwidth, resources) ?: "HLS"
}

private fun formatHlsVariantSubtitle(
    resolved: HlsResolvedVariant,
    context: Context,
    resources: Resources,
): String? {
    val parts = buildList {
        resolved.estimatedBytes?.takeIf { it > 0L }?.let { bytes ->
            add(resources.getString(R.string.download_hls_approx_size_fmt, Formatter.formatShortFileSize(context, bytes)))
        }
        formatHlsBitrate(resolved.variant.effectiveBandwidth, resources)?.let(::add)
        resolved.variant.videoCodecLabel?.let(::add)
        resolved.variant.frameRate?.takeIf { it > 0.0 }?.let { fps ->
            val label = if (fps % 1.0 == 0.0) fps.toInt().toString() else String.format(Locale.US, "%.1f", fps)
            add(resources.getString(R.string.download_hls_fps_fmt, label))
        }
        resolved.audioLabel?.takeIf { it.isNotBlank() }?.let(::add)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun formatHlsBitrate(
    bitsPerSec: Long,
    resources: Resources,
): String? {
    if (bitsPerSec <= 0L) return null
    return if (bitsPerSec >= 1_000_000L) {
        resources.getString(R.string.download_hls_bitrate_mbps_fmt, bitsPerSec / 1_000_000.0)
    } else {
        resources.getString(R.string.download_hls_bitrate_kbps_fmt, (bitsPerSec / 1_000L).toInt())
    }
}
