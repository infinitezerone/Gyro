package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.GyroAlertDialog
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import dev.gyro.core.model.time.formatDuration

/**
 * Centered remote-control card overlaid while an active DLNA cast session is connecting,
 * playing, paused, or reporting a connection error.
 */
@Composable
internal fun CastControlOverlay(
    sessionState: CastSessionState,
    onTogglePlayPause: () -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSetVolume: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onSwitchDevice: () -> Unit,
    onRetry: (CastDevice) -> Unit,
    onDisconnectResumeLocal: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sessionState is CastSessionState.Disconnected) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 72.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = GyroPlayer.Tokens.sheetBackgroundTranslucent,
            border = BorderStroke(0.8.dp, GyroColors.OverlayStroke),
        ) {
            Box(modifier = Modifier.padding(18.dp)) {
                when (sessionState) {
                    is CastSessionState.Connecting -> ConnectingCastBody(
                        state = sessionState,
                        onCancel = onDisconnect,
                    )
                    is CastSessionState.Connected -> ConnectedCastBody(
                        state = sessionState,
                        onTogglePlayPause = onTogglePlayPause,
                        onSeekRelative = onSeekRelative,
                        onSetVolume = onSetVolume,
                        onToggleMute = onToggleMute,
                        onSwitchDevice = onSwitchDevice,
                        onDisconnectResumeLocal = onDisconnectResumeLocal,
                        onDisconnect = onDisconnect,
                    )
                    is CastSessionState.Error -> ErrorCastBody(
                        state = sessionState,
                        onSwitchDevice = onSwitchDevice,
                        onRetry = onRetry,
                        onDismiss = onDisconnect,
                    )
                    CastSessionState.Disconnected -> Unit
                }
            }
        }
    }
}

@Composable
private fun ConnectingCastBody(
    state: CastSessionState.Connecting,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.2.dp,
                color = GyroColors.PrimaryLight,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.cast_status_connecting, state.device.name),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroPlayer.Tokens.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.mediaTitle.isNotBlank()) {
                    Text(
                        text = state.mediaTitle,
                        fontSize = 12.sp,
                        color = GyroPlayer.Tokens.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            CastTextPillButton(
                label = stringResource(R.string.cast_action_disconnect),
                isPrimary = false,
                onClick = onCancel,
            )
        }
    }
}

@Composable
private fun CastSupportedFormatsText(protocols: List<DlnaProtocolInfo>) {
    var showDetails by remember(protocols) { mutableStateOf(false) }
    val formats = remember(protocols) {
        prioritizeCastFormats(
            protocols.map { it.mimeType }.filter { it.isNotBlank() }.distinct(),
        )
    }
    if (formats.isEmpty()) return
    val shown = formats.take(4)
    val joined = shown.joinToString(" / ")
    val summary = if (formats.size > shown.size) {
        stringResource(R.string.cast_supported_formats_more, joined, formats.size)
    } else {
        joined
    }
    Surface(
        onClick = { showDetails = true },
        color = GyroPlayer.Tokens.sheetBackgroundTranslucent,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = stringResource(R.string.cast_supported_formats, summary),
            fontSize = 11.sp,
            color = GyroPlayer.Tokens.inkSecondary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
    if (showDetails) {
        GyroAlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(text = stringResource(R.string.cast_supported_formats_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(text = stringResource(R.string.cast_supported_formats_hint))
                    formats.forEach { format ->
                        Text(text = format, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                GyroButton(
                    text = stringResource(R.string.action_close),
                    onClick = { showDetails = false },
                    height = 38.dp,
                )
            },
        )
    }
}

private val COMMON_CAST_FORMATS = listOf(
    "video/mp4",
    "video/x-matroska",
    "video/webm",
    "video/x-msvideo",
    "video/avi",
    "video/mpeg",
    "video/mp2t",
    "video/x-ms-wmv",
    "video/quicktime",
    "audio/mpeg",
    "audio/flac",
    "audio/x-flac",
    "audio/mp4",
    "audio/aac",
    "audio/ogg",
    "audio/wav",
    "audio/x-wav",
)

/** Keeps common video/audio MIME types ahead of the renderer's long image/profile list. */
internal fun prioritizeCastFormats(formats: List<String>): List<String> =
    formats.sortedWith(
        compareBy<String> { format ->
            val normalized = format.lowercase()
            when {
                normalized in COMMON_CAST_FORMATS -> COMMON_CAST_FORMATS.indexOf(normalized)
                normalized.startsWith("video/") -> 100
                normalized.startsWith("audio/") -> 200
                else -> 300
            }
        }.thenBy { it.lowercase() },
    )

@Composable
private fun ConnectedCastBody(
    state: CastSessionState.Connected,
    onTogglePlayPause: () -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSetVolume: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onSwitchDevice: () -> Unit,
    onDisconnectResumeLocal: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val statusText = when (state.transportState) {
        CastTransportState.PLAYING -> stringResource(R.string.cast_status_playing, state.device.name)
        CastTransportState.PAUSED -> stringResource(R.string.cast_status_paused, state.device.name)
        CastTransportState.STOPPED,
        CastTransportState.NO_MEDIA,
        -> stringResource(R.string.cast_status_stopped, state.device.name)
        CastTransportState.TRANSITIONING,
        CastTransportState.IDLE,
        -> stringResource(R.string.cast_status_connecting, state.device.name)
    }
    val isRemotePlaying = state.transportState == CastTransportState.PLAYING

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Cast,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = statusText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroPlayer.Tokens.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.mediaTitle.isNotBlank()) {
                    Text(
                        text = state.mediaTitle,
                        fontSize = 12.sp,
                        color = GyroPlayer.Tokens.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.sinkProtocolInfo.isNotEmpty()) {
                    CastSupportedFormatsText(state.sinkProtocolInfo)
                }
            }
            if (state.durationMs > 0L) {
                Text(
                    text = "${formatDuration(state.positionMs)} / ${formatDuration(state.durationMs)}",
                    fontSize = 12.sp,
                    color = GyroPlayer.Tokens.inkSecondary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroCircleActionButton(
                onClick = { onSeekRelative(-15_000L) },
                icon = GyroIcons.FastRewind,
                contentDescription = "-15s",
                size = 42.dp,
                iconSize = 22.dp,
                containerColor = GyroColors.PanelCard,
                contentColor = GyroPlayer.Tokens.ink,
                border = null,
                hasDiffuseShadow = false,
            )
            Spacer(modifier = Modifier.width(16.dp))
            GyroCircleActionButton(
                onClick = onTogglePlayPause,
                icon = if (isRemotePlaying) GyroIcons.Pause else GyroIcons.Play,
                contentDescription = stringResource(
                    if (isRemotePlaying) R.string.cd_pause else R.string.cd_play,
                ),
                size = 50.dp,
                iconSize = 26.dp,
                containerColor = GyroColors.Primary,
                contentColor = GyroColors.OnPrimary,
                border = null,
                hasDiffuseShadow = false,
            )
            Spacer(modifier = Modifier.width(16.dp))
            GyroCircleActionButton(
                onClick = { onSeekRelative(15_000L) },
                icon = GyroIcons.FastForward,
                contentDescription = "+15s",
                size = 42.dp,
                iconSize = 22.dp,
                containerColor = GyroColors.PanelCard,
                contentColor = GyroPlayer.Tokens.ink,
                border = null,
                hasDiffuseShadow = false,
            )
        }

        if (state.device.renderingControlUrl != null && state.volume >= 0) {
            var draggingVolume by remember(state.device.id) { mutableStateOf<Float?>(null) }
            val displayVolume = (draggingVolume ?: state.volume.toFloat()).coerceIn(0f, 100f)
            val displayVolumeInt = displayVolume.toInt()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = if (state.isMuted || displayVolumeInt == 0) {
                            GyroIcons.VolumeMute
                        } else {
                            GyroIcons.VolumeHigh
                        },
                        contentDescription = stringResource(R.string.cast_volume_label, displayVolumeInt),
                        tint = GyroPlayer.Tokens.inkSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Slider(
                    value = displayVolume,
                    onValueChange = { next ->
                        draggingVolume = next
                        onSetVolume(next.toInt())
                    },
                    onValueChangeFinished = {
                        draggingVolume?.let { finalValue ->
                            onSetVolume(finalValue.toInt())
                        }
                        draggingVolume = null
                    },
                    valueRange = 0f..100f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = GyroColors.PrimaryLight,
                        activeTrackColor = GyroColors.PrimaryLight,
                        inactiveTrackColor = GyroColors.PanelTrack,
                    ),
                )
                Text(
                    text = "$displayVolumeInt%",
                    fontSize = 11.sp,
                    color = GyroPlayer.Tokens.inkSecondary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            CastTextPillButton(
                label = stringResource(R.string.cast_action_switch_device),
                isPrimary = false,
                onClick = onSwitchDevice,
            )
            CastTextPillButton(
                label = stringResource(R.string.cast_action_disconnect),
                isPrimary = false,
                onClick = onDisconnect,
            )
            CastTextPillButton(
                label = stringResource(R.string.cast_action_resume_phone),
                isPrimary = true,
                onClick = onDisconnectResumeLocal,
            )
        }
    }
}

@Composable
private fun ErrorCastBody(
    state: CastSessionState.Error,
    onSwitchDevice: () -> Unit,
    onRetry: (CastDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Cast,
                contentDescription = null,
                tint = GyroColors.Error,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = stringResource(R.string.cast_status_error, state.message),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.Error,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            CastTextPillButton(
                label = stringResource(R.string.cast_action_switch_device),
                isPrimary = false,
                onClick = onSwitchDevice,
            )
            state.device?.let { device ->
                CastTextPillButton(
                    label = stringResource(R.string.cast_action_retry),
                    isPrimary = true,
                    onClick = { onRetry(device) },
                )
            }
            CastTextPillButton(
                label = stringResource(R.string.cast_action_disconnect),
                isPrimary = false,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun CastTextPillButton(
    label: String,
    isPrimary: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (isPrimary) GyroColors.Primary else GyroColors.PanelCard,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isPrimary) GyroColors.OnPrimary else GyroPlayer.Tokens.ink,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}
