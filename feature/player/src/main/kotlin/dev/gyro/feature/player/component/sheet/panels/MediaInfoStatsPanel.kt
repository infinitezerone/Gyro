package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.MediaInfoRow
import dev.gyro.feature.player.component.sheet.common.formatBitrate
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import java.util.Locale

/**
 * 媒体信息与性能诊断合体看板 (MediaInfoStatsPanel)
 */
@Composable
internal fun MediaInfoStatsPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val resolvedInfo = state.mediaInfo ?: MediaInfo(
        videoResolution = if (state.videoWidth > 0 && state.videoHeight > 0) {
            "${state.videoWidth} × ${state.videoHeight}"
        } else {
            ""
        },
        videoFps = state.fps,
        hwdecCurrent = state.hwdec,
        droppedFrames = state.droppedFrames,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RealtimeStatsSection(state = state, callbacks = callbacks)
        MediaInfoSection(state = state, resolvedInfo = resolvedInfo)
    }
}

@Composable
private fun RealtimeStatsSection(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.stats_realtime_section))
        GyroSettingsGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PerformanceSnapshotRow(state = state)

                Text(
                    text = stringResource(R.string.stats_live_bitrate_fmt, formatBitrate(state.videoBitrate)),
                    fontSize = 11.sp,
                    color = GyroColors.TextSecondary,
                )

                val samples = when {
                    state.bitrateHistory.size >= 2 -> state.bitrateHistory
                    state.bitrateHistory.size == 1 -> listOf(state.bitrateHistory[0], state.bitrateHistory[0])
                    state.videoBitrate > 0 -> listOf(state.videoBitrate, state.videoBitrate)
                    else -> emptyList()
                }
                BitrateChart(samples = samples)
            }

            GyroGroupDivider()
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                val avSyncMs = state.avSyncSec * 1000.0
                val avSyncText = String.format(Locale.US, "%+.1f ms", avSyncMs)
                MediaInfoRow(
                    label = stringResource(R.string.stats_av_sync_label),
                    value = avSyncText,
                )
                if (state.displayFps > 0.0) {
                    val dispText = if (state.estimatedDisplayFps > 0.0) {
                        "${String.format(Locale.US, "%.1f", state.estimatedDisplayFps)} / ${String.format(Locale.US, "%.0f", state.displayFps)} Hz"
                    } else {
                        "${String.format(Locale.US, "%.1f", state.displayFps)} Hz"
                    }
                    MediaInfoRow(
                        label = stringResource(R.string.stats_display_fps_label),
                        value = dispText,
                    )
                }
            }

            GyroGroupDivider()
            GyroSwitchRow(
                title = stringResource(R.string.stats_overlay_screen_title),
                icon = GyroIcons.Monitoring,
                checked = state.statsOverlayEnabled,
                onCheckedChange = callbacks.onToggleStatsOverlay,
            )
        }
    }
}

@Composable
private fun PerformanceSnapshotRow(state: PlayerSheetUiState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                val pulseAlpha by infiniteTransition.animateFloat(
                    initialValue = 0.4f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(800, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "fpsPulse",
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(GyroColors.AccentGreenStrong.copy(alpha = pulseAlpha)),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = if (state.fps > 0) {
                        "${String.format(Locale.US, "%.1f", state.fps)} FPS"
                    } else {
                        stringResource(R.string.stats_fps_placeholder)
                    },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.TextPrimary,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Text(
                text = stringResource(R.string.stats_fps_label),
                fontSize = 11.sp,
                color = GyroColors.TextSecondary,
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val dropText = if (state.decoderDroppedFrames > 0L) {
                "${state.droppedFrames} (${state.decoderDroppedFrames} dec)"
            } else {
                "${state.droppedFrames}"
            }
            Text(
                text = dropText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (state.droppedFrames > 0) GyroColors.AccentOrange else GyroColors.AccentGreenStrong,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = stringResource(R.string.stats_dropped_total),
                fontSize = 11.sp,
                color = GyroColors.TextSecondary,
            )
        }

        Column(horizontalAlignment = Alignment.End) {
            val hwdecText = when (state.hwdecMode) {
                HwdecMode.HARDWARE_COPY -> stringResource(R.string.hwdec_copy)
                HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.hwdec_direct)
                HwdecMode.SOFTWARE -> stringResource(R.string.hwdec_sw)
            }
            Text(
                text = hwdecText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = GyroColors.Primary,
            )
            Text(
                text = stringResource(R.string.stats_decode_pipeline),
                fontSize = 11.sp,
                color = GyroColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun BitrateChart(samples: List<Long>) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.25f)),
    ) {
        if (samples.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.stats_sampling_bitrate),
                    fontSize = 11.sp,
                    color = GyroColors.TextSecondary,
                )
            }
        } else {
            val maxVal = maxOf(samples.maxOrNull() ?: 1L, 100_000L).toFloat() * 1.15f
            val chartColor = GyroColors.Primary
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                val w = size.width
                val h = size.height
                val stepX = w / (samples.size - 1).coerceAtLeast(1)
                val path = Path()

                samples.forEachIndexed { idx, v ->
                    val clamped = v.coerceAtLeast(0L).toFloat()
                    val norm = (clamped / maxVal).coerceIn(0f, 1f)
                    val x = idx * stepX
                    val y = h - (norm * h)
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = chartColor,
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

@Composable
private fun MediaInfoSection(
    state: PlayerSheetUiState,
    resolvedInfo: MediaInfo,
) {
    val codec = resolvedInfo.videoCodec.ifBlank { stringResource(R.string.common_unknown) }
    val resolution = resolvedInfo.videoResolution.ifBlank {
        if (state.videoWidth > 0) {
            "${state.videoWidth} × ${state.videoHeight}"
        } else {
            stringResource(R.string.common_unknown)
        }
    }
    val hdr = if (state.isHdr) {
        if (state.hdrFormat.isNotBlank()) state.hdrFormat else "HDR"
    } else {
        stringResource(R.string.dynamic_range_sdr)
    }
    val aCodec = resolvedInfo.audioCodec.ifBlank { stringResource(R.string.common_unknown) }
    val channels = resolvedInfo.audioChannels.ifBlank { stringResource(R.string.audio_channels_default) }

    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.info_source_section))
        GyroSettingsGroup {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                MediaInfoRow(label = stringResource(R.string.info_video_codec), value = shortCodecName(codec))
                MediaInfoRow(label = stringResource(R.string.info_native_resolution), value = resolution)
                MediaInfoRow(label = stringResource(R.string.info_dynamic_range), value = hdr)
                if (resolvedInfo.videoFps > 0) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_native_framerate),
                        value = "${String.format(Locale.US, "%.3f", resolvedInfo.videoFps)} FPS",
                    )
                }
                MediaInfoRow(
                    label = stringResource(R.string.info_audio_codec_channels),
                    value = "${shortCodecName(aCodec)} · $channels",
                )
                if (resolvedInfo.audioSampleRate > 0) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_audio_sample_rate),
                        value = resolvedInfo.formattedSampleRate,
                    )
                }
                if (resolvedInfo.audioOutputDriver.isNotBlank()) {
                    MediaInfoRow(
                        label = stringResource(R.string.stats_audio_output),
                        value = resolvedInfo.audioOutputDriver.uppercase(),
                    )
                }
                if (resolvedInfo.pixelFormat.isNotBlank()) {
                    val colorInfo = listOfNotNull(
                        resolvedInfo.pixelFormat,
                        resolvedInfo.colorSpace.takeIf { it.isNotBlank() },
                        resolvedInfo.colorPrimaries.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    MediaInfoRow(
                        label = stringResource(R.string.stats_pixel_format),
                        value = colorInfo,
                    )
                }
                if (resolvedInfo.containerFormat.isNotBlank()) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_container_type),
                        value = resolvedInfo.containerFormat.substringBefore(',').trim().uppercase(),
                    )
                }
                if (resolvedInfo.fileSize > 0) {
                    MediaInfoRow(label = stringResource(R.string.info_file_size), value = resolvedInfo.formattedFileSize)
                }
                if (resolvedInfo.durationMs > 0) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_source_duration),
                        value = formatDuration(resolvedInfo.durationMs),
                    )
                }
            }
        }
    }
}
