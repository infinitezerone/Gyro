package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.RENDER_BACKEND_GPU_NEXT
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.MediaInfoRow
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import java.util.Locale

/**
 * 媒体信息面板 (MediaInfoPanel)：仅展示片源容器、视频流、色彩与音频流规格。
 */
@Composable
internal fun MediaInfoStatsPanelContent(
    state: PlayerSheetUiState,
    @Suppress("UNUSED_PARAMETER") callbacks: PlayerSheetCallbacks,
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
        MediaInfoSection(state = state, resolvedInfo = resolvedInfo)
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
                val displayFps = resolvedInfo.videoDemuxFps.takeIf { it > 0 } ?: resolvedInfo.videoFps
                if (displayFps > 0) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_native_framerate),
                        value = "${String.format(Locale.US, "%.3f", displayFps)} FPS",
                    )
                }
                if (resolvedInfo.effectiveVideoBitrate > 0) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_video_bitrate),
                        value = resolvedInfo.formattedVideoBitrate,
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
                if (resolvedInfo.effectiveAudioBitrate > 0) {
                    MediaInfoRow(
                        label = stringResource(R.string.info_audio_bitrate),
                        value = resolvedInfo.formattedAudioBitrate,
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
                if (state.mpvVersion.isNotBlank()) {
                    MediaInfoRow(
                        label = stringResource(R.string.stats_engine_version),
                        value = "mpv ${state.mpvVersion}",
                    )
                }
                val backendValue = resolvedInfo.renderBackend.ifBlank { state.activeRenderBackend.persistedKey }
                if (backendValue.isNotBlank()) {
                    MediaInfoRow(
                        label = stringResource(R.string.stats_render_backend),
                        value = backendValue,
                    )
                }
                if (resolvedInfo.libplaceboVersion.isNotBlank() && backendValue == RENDER_BACKEND_GPU_NEXT) {
                    MediaInfoRow(
                        label = stringResource(R.string.stats_libplacebo_version),
                        value = resolvedInfo.libplaceboVersion,
                    )
                }
            }
        }
    }
}
