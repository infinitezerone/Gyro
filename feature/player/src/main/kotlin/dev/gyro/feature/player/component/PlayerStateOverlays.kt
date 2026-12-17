package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroSnackbarHost
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.feature.player.RenderBackendNotice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

/**
 * Full-screen state cards that sit above the video surface: load failure, empty library, and the
 * buffering spinner. They take no engine state - the caller decides when they apply - so a
 * playback-state change never pulls the player layout into recomposition on their behalf.
 */
@Composable
fun PlayerPlaybackErrorCard(
    error: Throwable,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    failureReason: PlaybackFailureReason? = null,
    onRetryWithSoftware: (() -> Unit)? = null,
    onSkipNext: (() -> Unit)? = null,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    // The cause is not rendered directly; keeping it as a parameter makes the failure identity
    // part of the composable's inputs, so switching to a different error does not reuse stale content.
    @Suppress("UNUSED_EXPRESSION")
    error
    val descriptionRes = when (failureReason) {
        is PlaybackFailureReason.FileNotFound -> R.string.player_error_file_not_found
        is PlaybackFailureReason.PermissionDenied -> R.string.player_error_permission_denied
        is PlaybackFailureReason.CodecCrash -> R.string.player_error_codec_crash
        // Not a broken file: the player stopped answering, so saying "corrupted or unsupported"
        // sends the user to fix the wrong thing.
        is PlaybackFailureReason.PlayerUnresponsive -> R.string.player_error_stalled
        is PlaybackFailureReason.DemuxError,
        PlaybackFailureReason.Unknown,
        null -> R.string.player_error_desc
    }
    // Plain Box, not Material3 Surface: Surface attaches an empty pointerInput node that blocks
    // touches underneath. Only the buttons below should consume taps; text/card area stays through.
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.82f))
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = GyroIcons.Error,
                contentDescription = null,
                tint = GyroColors.Error,
                modifier = Modifier.size(54.dp)
            )
            Text(
                text = stringResource(R.string.player_error_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = stringResource(descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f)
            )
            if (failureReason !is PlaybackFailureReason.PlayerUnresponsive) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GyroColors.Primary,
                            contentColor = GyroColors.OnPrimary,
                        )
                    ) {
                        Icon(GyroIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_retry))
                    }
                    if (onRetryWithSoftware != null) {
                        OutlinedButton(
                            onClick = onRetryWithSoftware,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) {
                            Text(stringResource(R.string.hwdec_sw))
                        }
                    }
                    if (onSkipNext != null) {
                        OutlinedButton(
                            onClick = onSkipNext,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) {
                            Icon(GyroIcons.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_skip_next))
                        }
                    }
                }
            }
            if (onOpenDiagnostics != null) {
                TextButton(
                    onClick = onOpenDiagnostics,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.8f)),
                ) {
                    Icon(GyroIcons.Help, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.player_error_open_diagnostics))
                }
            }
        }
    }
}

/**
 * 渲染后端创建失败卡片。
 *
 * 与 [PlayerPlaybackErrorCard] 独立：mpv 不会因为 render context 创建失败进入 ERROR，
 * 所以后端的失败必须有自己的展示通道，而不是借用播放错误状态。
 *
 * 只有显式 gpu-next 失败时才提供"切换到 gpu"：自动档已经试过 gpu，gpu 档自身失败更是无从
 * 切换，给出按钮只会是无效操作，因此那种情况改为展示恢复提示。
 */
@Composable
fun PlayerRenderBackendFailureCard(
    errorCode: Int,
    canSwitchToGpu: Boolean,
    onSwitchToGpu: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.82f))
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = GyroIcons.Error,
                contentDescription = null,
                tint = GyroColors.Error,
                modifier = Modifier.size(54.dp)
            )
            Text(
                text = stringResource(
                    if (canSwitchToGpu) {
                        R.string.player_render_backend_failed_message_fmt
                    } else {
                        R.string.player_render_backend_failed_generic_message_fmt
                    },
                    errorCode,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f)
            )
            if (canSwitchToGpu) {
                OutlinedButton(
                    onClick = onSwitchToGpu,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                ) {
                    Text(stringResource(R.string.player_render_backend_failed_switch))
                }
            } else {
                Text(
                    text = stringResource(R.string.player_render_backend_failed_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.5f)
                )
            }
            if (onOpenDiagnostics != null) {
                TextButton(
                    onClick = onOpenDiagnostics,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.8f)),
                ) {
                    Icon(GyroIcons.Help, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.player_error_open_diagnostics))
                }
            }
        }
    }
}

/**
 * 错误浮层的展示输入。
 *
 * 状态字段聚合成普通容器，动作仍作为独立参数传入：可变的 lambda 塞进状态容器会让它既不是
 * 纯数据、也无法稳定比较，反而把"HUD 状态"和"回调"两件事搅在一起。
 */
data class PlayerErrorUiState(
    /** 直接持有 domain 的 sealed 结论，而不是把它拆成两个可独立存在的字段。 */
    val backendNotice: RenderBackendNotice = RenderBackendNotice.None,
    val playbackError: Throwable? = null,
    val failureReason: PlaybackFailureReason? = null,
    val isPipLayout: Boolean = false,
)

/**
 * 全屏错误卡片的唯一裁决点。
 *
 * 同一时刻只允许存在一张卡片：后端创建失败解释了"为什么完全没有画面"，因此优先于
 * 通用播放错误卡片。两个卡片各自独立聚合状态，但展示在这里互斥收敛。
 */
@Composable
fun BoxScope.PlayerErrorOverlayHost(
    state: PlayerErrorUiState,
    onSwitchToGpu: () -> Unit,
    onRetry: () -> Unit,
    onSkipNext: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onRetryWithSoftware: (() -> Unit)? = null,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    if (state.isPipLayout) return
    val playbackError = state.playbackError
    val backendFailure = state.backendNotice as? RenderBackendNotice.Failed
    when {
        backendFailure != null -> PlayerRenderBackendFailureCard(
            errorCode = backendFailure.errorCode,
            canSwitchToGpu = backendFailure.canSwitchToGpu,
            onSwitchToGpu = onSwitchToGpu,
            onOpenDiagnostics = onOpenDiagnostics,
            modifier = modifier.align(Alignment.Center),
        )
        playbackError != null -> PlayerPlaybackErrorCard(
            error = playbackError,
            onRetry = onRetry,
            failureReason = state.failureReason,
            onRetryWithSoftware = onRetryWithSoftware,
            onSkipNext = onSkipNext,
            onOpenDiagnostics = onOpenDiagnostics,
            modifier = modifier.align(Alignment.Center),
        )
    }
}

/**
 * 空态浮层：只在"打开时就没什么可播"时出现。
 *
 * Once a file has been shown, leaving the screen tears the session down, and the still-composed
 * player would repaint itself as "nothing to play" for the length of the exit transition, so the
 * caller keeps the sticky `hasEverHadContent` fact.
 */
@Composable
fun BoxScope.PlayerEmptyStateOverlay(
    visible: Boolean,
    onOpenFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    PlayerEmptyStateCard(
        onOpenFile = onOpenFile,
        modifier = modifier.align(Alignment.Center),
    )
}

/**
 * 瞬时提示层：没有抽屉时贴在屏幕底部，抽屉打开（竖屏）时上移到顶部，避免被面板遮住。
 */
@Composable
fun BoxScope.PlayerNoticeStage(
    message: String?,
    showControls: Boolean,
    sheetOpen: Boolean,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    isLandscape: Boolean,
    landscapeHorizontalInset: Dp,
    modifier: Modifier = Modifier,
) {
    val noticeOnTop = sheetOpen && !isLandscape
    val noticeStartPadding = if (isLandscape) landscapeHorizontalInset + 16.dp else 16.dp
    val noticeBottomPadding = if (showControls) {
        if (isLandscape) 124.dp else 132.dp
    } else {
        28.dp
    }
    PlayerNoticePill(
        visible = !isPipLayout && !hideChrome && message != null,
        message = message,
        modifier = if (noticeOnTop) {
            modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 16.dp, start = 16.dp, end = 16.dp)
        } else {
            modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = noticeStartPadding, bottom = noticeBottomPadding)
        },
    )
}

/** 自动档回退提示：本次确实回退到 gpu 时提示一次。 */
@Composable
fun BoxScope.PlayerBackendFallbackSnackbar(
    fellBackToGpu: Boolean,
    isPipLayout: Boolean,
    modifier: Modifier = Modifier,
) {
    val hostState = remember { SnackbarHostState() }
    val hint = stringResource(R.string.player_render_backend_auto_fallback)
    // 只以"是否回退"为 key：进出小窗不该让同一次回退重复弹一次。
    LaunchedEffect(fellBackToGpu) {
        if (!fellBackToGpu) return@LaunchedEffect
        hostState.showSnackbar(hint)
    }
    if (!isPipLayout) {
        GyroSnackbarHost(
            hostState = hostState,
            modifier = modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 96.dp),
        )
    }
}

/** 字幕缺少字体时的温和提示：首次检测到缺字时提示，并提供一键导入入口。 */
@Composable
fun BoxScope.PlayerMissingSubtitleFontSnackbar(
    missingFonts: List<String>,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    onImportFonts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hostState = remember { SnackbarHostState() }
    val primaryFont = missingFonts.firstOrNull().orEmpty()
    val fontSummary = when {
        missingFonts.isEmpty() -> ""
        missingFonts.size == 1 -> primaryFont
        else -> stringResource(R.string.sub_missing_fonts_more_fmt, primaryFont, missingFonts.size)
    }
    val message = if (fontSummary.isNotEmpty()) {
        stringResource(R.string.sub_missing_fonts_snackbar_fmt, fontSummary)
    } else {
        ""
    }
    val actionLabel = stringResource(R.string.sub_missing_fonts_import_action)
    val importFontsState = rememberUpdatedState(onImportFonts)

    LaunchedEffect(missingFonts) {
        if (missingFonts.isEmpty() || message.isEmpty()) return@LaunchedEffect
        val result = hostState.showSnackbar(
            message = message,
            actionLabel = actionLabel,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) {
            importFontsState.value()
        }
    }

    if (!isPipLayout && !hideChrome) {
        GyroSnackbarHost(
            hostState = hostState,
            modifier = modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 96.dp),
        )
    }
}

internal fun formatBufferingPercent(bufferingPercent: Int): String? =
    if (bufferingPercent in 1..99) "$bufferingPercent%" else null

internal fun formatBufferingSpeed(speedBytesPerSec: Long): String? = when {
    speedBytesPerSec >= 1024L * 1024L ->
        String.format(Locale.US, "%.1f MB/s", speedBytesPerSec / (1024.0 * 1024.0))
    speedBytesPerSec >= 1024L ->
        String.format(Locale.US, "%.0f KB/s", speedBytesPerSec / 1024.0)
    speedBytesPerSec > 0L ->
        String.format(Locale.US, "%d B/s", speedBytesPerSec)
    else -> null
}

@Composable
fun PlayerBufferingSpinner(
    modifier: Modifier = Modifier,
    diagnosticsFlow: StateFlow<PlaybackDiagnostics>? = null,
    isNetworkSource: Boolean = false,
    loadingIndicator: @Composable () -> Unit = {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp),
        )
    },
) {
    val diagnostics = diagnosticsFlow?.collectAsStateWithLifecycle()?.value
    val percentText = formatBufferingPercent(diagnostics?.cacheBufferingPercent ?: 0)
    val speedText = formatBufferingSpeed(diagnostics?.cacheSpeedBytesPerSec ?: 0L)
    val primaryText = when {
        percentText != null -> percentText
        isNetworkSource && speedText != null -> stringResource(R.string.player_buffering_loading)
        isNetworkSource -> stringResource(R.string.player_buffering_connecting)
        else -> ""
    }
    val textShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.75f),
            offset = Offset(0f, 1f),
            blurRadius = 4f,
        )
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        loadingIndicator()
        Spacer(Modifier.height(10.dp))
        Text(
            text = primaryText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.94f),
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 120.dp)
                .height(18.dp),
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
                lineHeight = 18.sp,
                shadow = textShadow,
            ),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = speedText.orEmpty(),
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.72f),
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 120.dp)
                .height(16.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
                lineHeight = 16.sp,
                shadow = textShadow,
            ),
        )
    }
}

@Composable
fun PlayerEmptyStateCard(
    onOpenFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.82f))
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = GyroIcons.VideoLibrary,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(54.dp)
            )
            Text(
                text = stringResource(R.string.player_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = stringResource(R.string.player_empty_desc),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f)
            )
            Button(
                onClick = onOpenFile,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = GyroColors.OnPrimary,
                )
            ) {
                Icon(GyroIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_open_file))
            }
        }
    }
}

/**
 * Live hardware decoding, framerate, and bitrate diagnostics overlay.
 */
@Composable
fun PlayerStatsOverlay(
    diagnosticsFlow: StateFlow<PlaybackDiagnostics>,
    videoDimensions: VideoDimensions,
    videoFrameRate: Float,
    hwdecMode: HwdecMode,
    bitrate: Long,
    modifier: Modifier = Modifier,
    hdrLabel: String? = null,
    mediaInfoFlow: StateFlow<MediaInfo?> = remember { MutableStateFlow(null) },
    mediaTitle: String = "",
    hwdecCurrent: String = "",
    speed: Float = 1f,
    deband: Boolean = false,
    shaderLabel: String = "",
    audioPassthrough: Boolean = false,
    timePosMs: () -> Long = { 0L },
    bufferedPosMs: () -> Long = { 0L },
    isLandscape: Boolean = false,
    subtitleSummary: String = "",
    sourceTypeLabel: String = "",
    onDismiss: (() -> Unit)? = null,
) {
    val telemetry by diagnosticsFlow.collectAsStateWithLifecycle()
    val mediaInfo by mediaInfoFlow.collectAsStateWithLifecycle()
    val currentPosProvider by rememberUpdatedState(timePosMs)
    val currentBufProvider by rememberUpdatedState(bufferedPosMs)
    var bufferAheadSec by remember { mutableDoubleStateOf(0.0) }

    LaunchedEffect(Unit) {
        while (isActive) {
            val aheadMs = (currentBufProvider() - currentPosProvider()).coerceAtLeast(0L)
            bufferAheadSec = aheadMs / 1000.0
            delay(1000)
        }
    }

    StatsDiagnosticOverlay(
        fps = telemetry.fps,
        droppedFrames = telemetry.droppedFrames,
        decoderDroppedFrames = telemetry.decoderDroppedFrames,
        voDroppedFrames = telemetry.voDroppedFrames,
        mistimedFrames = telemetry.mistimedFrames,
        voDelayedFrames = telemetry.voDelayedFrames,
        avSyncSec = telemetry.avSyncSec,
        totalAvSyncChangeSec = telemetry.totalAvSyncChangeSec,
        audioDelaySec = telemetry.audioDelaySec,
        displayFps = telemetry.displayFps,
        estimatedDisplayFps = telemetry.estimatedDisplayFps,
        containerFps = telemetry.containerFps,
        vsyncRatio = telemetry.vsyncRatio,
        audioBitrate = telemetry.audioBitrate,
        hwdecMode = hwdecMode,
        hwdecCurrent = hwdecCurrent,
        bitrate = bitrate.takeIf { it > 0L } ?: telemetry.videoBitrate,
        hdrLabel = hdrLabel,
        sourceWidth = videoDimensions.width,
        sourceHeight = videoDimensions.height,
        sourceFrameRate = videoFrameRate,
        mediaInfo = mediaInfo,
        mediaTitle = mediaTitle,
        speed = speed,
        deband = deband,
        shaderLabel = shaderLabel,
        audioPassthrough = audioPassthrough,
        cacheDurationSec = telemetry.cacheDurationSec,
        cacheForwardBytes = telemetry.cacheForwardBytes,
        cacheTotalBytes = telemetry.cacheTotalBytes,
        cacheSpeedBytesPerSec = telemetry.cacheSpeedBytesPerSec,
        bufferAheadSec = bufferAheadSec.takeIf { it > 0.0 },
        isLandscape = isLandscape,
        subtitleSummary = subtitleSummary,
        sourceTypeLabel = sourceTypeLabel,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

