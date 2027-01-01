package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.RENDER_BACKEND_GPU_NEXT
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerMediaInfoStatsPanelUiState
import dev.gyro.feature.player.component.sheet.common.MediaInfoRow
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Media info panel (MediaInfoPanel): shows only source container, video stream, color and audio stream specs. */
@Composable
internal fun MediaInfoStatsPanelContent(
    state: PlayerMediaInfoStatsPanelUiState,
    @Suppress("UNUSED_PARAMETER") callbacks: PlayerSheetCallbacks,
) {
    val resolvedInfo = state.mediaInfo ?: MediaInfo(
        videoResolution = if (state.videoWidth > 0 && state.videoHeight > 0) {
            "${state.videoWidth} × ${state.videoHeight}"
        } else {
            ""
        },
        hwdecCurrent = state.hwdec,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val displayPath = sanitizePathForDisplay(resolvedInfo.pathOrUri)
        if (resolvedInfo.title.isNotBlank() || displayPath.isNotBlank()) {
            FileInfoSection(
                title = resolvedInfo.title,
                path = displayPath,
            )
        }
        MediaInfoSection(state = state, resolvedInfo = resolvedInfo)
    }
}

@Composable
private fun FileInfoSection(
    title: String,
    path: String,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(title = stringResource(R.string.media_details_section_file))
        GyroSettingsGroup {
            if (title.isNotBlank()) {
                CopyableMediaInfoRow(
                    label = stringResource(R.string.video_details_filename),
                    value = title,
                )
            }
            if (title.isNotBlank() && path.isNotBlank()) {
                GyroGroupDivider()
            }
            if (path.isNotBlank()) {
                CopyableMediaInfoRow(
                    label = stringResource(R.string.media_details_path),
                    value = path,
                )
            }
        }
    }
}

@Composable
private fun CopyableMediaInfoRow(
    label: String,
    value: String,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(value) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(1_200L)
        copied = false
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                fontSize = 11.5.sp,
                color = GyroColors.TextSecondary,
            )
            Text(
                text = value,
                fontSize = 13.sp,
                color = GyroColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = {
                scope.launch { clipboard.setPlainText(value, label = label) }
                copied = true
            },
            modifier = Modifier.size(44.dp),
        ) {
            Icon(
                imageVector = if (copied) GyroIcons.Check else GyroIcons.ContentCopy,
                contentDescription = stringResource(
                    if (copied) R.string.media_details_copied else R.string.action_copy,
                ),
                tint = if (copied) GyroColors.AccentGreenStrong else GyroColors.TextMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun sanitizePathForDisplay(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    // Strip user:pass@ credentials from HTTP/RTSP/SMB URIs before displaying or copying.
    return trimmed.replace(Regex("""^(https?|rtsp|rtmp|smb|ftp)://[^/@\s]+@""", RegexOption.IGNORE_CASE), "$1://")
}

@Composable
private fun MediaInfoSection(
    state: PlayerMediaInfoStatsPanelUiState,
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
        SheetSectionHeader(title = stringResource(R.string.info_source_section))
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
