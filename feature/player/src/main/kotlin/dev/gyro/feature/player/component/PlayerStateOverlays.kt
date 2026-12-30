package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroSnackbarHost
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.playback.model.NetworkErrorKind
import dev.gyro.core.playback.model.PlaybackFailureReason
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
private data class PlaybackErrorDisplay(
    val titleRes: Int,
    val descriptionRes: Int,
    val technicalDetail: String? = null,
)

private fun resolvePlaybackErrorDisplay(reason: PlaybackFailureReason?): PlaybackErrorDisplay =
    when (reason) {
        is PlaybackFailureReason.NetworkError -> when (reason.kind) {
            NetworkErrorKind.SSL -> PlaybackErrorDisplay(
                titleRes = R.string.player_error_network_ssl_title,
                descriptionRes = R.string.player_error_network_ssl_desc,
                technicalDetail = reason.detail.takeIf { it.isNotBlank() },
            )
            NetworkErrorKind.TIMEOUT -> PlaybackErrorDisplay(
                titleRes = R.string.player_error_network_timeout_title,
                descriptionRes = R.string.player_error_network_timeout_desc,
                technicalDetail = reason.detail.takeIf { it.isNotBlank() },
            )
            NetworkErrorKind.CONNECTION -> PlaybackErrorDisplay(
                titleRes = R.string.player_error_network_conn_title,
                descriptionRes = R.string.player_error_network_conn_desc,
                technicalDetail = reason.detail.takeIf { it.isNotBlank() },
            )
            NetworkErrorKind.AUTH_OR_FORBIDDEN -> PlaybackErrorDisplay(
                titleRes = R.string.player_error_network_auth_title,
                descriptionRes = R.string.player_error_network_auth_desc,
                technicalDetail = reason.detail.takeIf { it.isNotBlank() },
            )
            NetworkErrorKind.NOT_FOUND -> PlaybackErrorDisplay(
                titleRes = R.string.player_error_network_not_found_title,
                descriptionRes = R.string.player_error_network_not_found_desc,
                technicalDetail = reason.detail.takeIf { it.isNotBlank() },
            )
        }
        is PlaybackFailureReason.UnsupportedFormat -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_format_title,
            descriptionRes = R.string.player_error_format_desc,
        )
        is PlaybackFailureReason.NothingToPlay -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_nothing_to_play_title,
            descriptionRes = R.string.player_error_nothing_to_play_desc,
        )
        is PlaybackFailureReason.AudioOutputFailed -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_audio_output_title,
            descriptionRes = R.string.player_error_audio_output_desc,
        )
        is PlaybackFailureReason.VideoOutputFailed -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_video_output_title,
            descriptionRes = R.string.player_error_video_output_desc,
        )
        is PlaybackFailureReason.FileNotFound -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_title,
            descriptionRes = R.string.player_error_file_not_found,
        )
        is PlaybackFailureReason.PermissionDenied -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_title,
            descriptionRes = R.string.player_error_permission_denied,
        )
        is PlaybackFailureReason.DemuxError -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_title,
            descriptionRes = R.string.player_error_desc,
        )
        PlaybackFailureReason.Unknown,
        null -> PlaybackErrorDisplay(
            titleRes = R.string.player_error_title,
            descriptionRes = R.string.player_error_unknown_desc,
        )
    }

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
    val display = resolvePlaybackErrorDisplay(failureReason)
    // Plain Box, not Material3 Surface: Surface attaches an empty pointerInput node that blocks
    // touches underneath. Only the buttons below should consume taps; text/card area stays through.
    val cardShape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .padding(horizontal = 24.dp)
            .widthIn(min = 260.dp, max = 360.dp)
            .clip(cardShape)
            .background(Color(0xD9101218))
            .border(1.dp, Color.White.copy(alpha = 0.12f), cardShape)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Error.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Error,
                    contentDescription = null,
                    tint = GyroColors.Error,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(display.titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(display.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                lineHeight = 19.sp,
            )
            display.technicalDetail?.let { detail ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    color = Color.White.copy(alpha = 0.44f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            // Stacked hierarchy keeps every button roomy on narrow portrait screens:
            // primary retry spans full width, secondary actions share a balanced row underneath.
            Button(
                onClick = onRetry,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = GyroColors.OnPrimary,
                ),
            ) {
                Icon(GyroIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_retry),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (onRetryWithSoftware != null || onSkipNext != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRetryWithSoftware != null) {
                        OutlinedButton(
                            onClick = onRetryWithSoftware,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) {
                            Text(
                                text = stringResource(R.string.hwdec_sw),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (onSkipNext != null) {
                        OutlinedButton(
                            onClick = onSkipNext,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) {
                            Icon(GyroIcons.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_skip_next),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (onOpenDiagnostics != null) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = onOpenDiagnostics,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.78f)),
                ) {
                    Icon(GyroIcons.Help, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.player_error_open_diagnostics),
                        maxLines = 1,
                        softWrap = false,
                    )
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
 * 只有显式 gpu-next 失败时才提供"切换到 gpu"：gpu 档自身失败无从切换，
 * 给出按钮只会是无效操作，因此那种情况改为展示恢复提示。
 */
@Composable
fun PlayerRenderBackendFailureCard(
    errorCode: Int,
    canSwitchToGpu: Boolean,
    onSwitchToGpu: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    val cardShape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .padding(horizontal = 24.dp)
            .widthIn(min = 260.dp, max = 360.dp)
            .clip(cardShape)
            .background(Color(0xD9101218))
            .border(1.dp, Color.White.copy(alpha = 0.12f), cardShape)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Error.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Error,
                    contentDescription = null,
                    tint = GyroColors.Error,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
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
                color = Color.White.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
                lineHeight = 19.sp,
            )
            Spacer(modifier = Modifier.height(18.dp))
            if (canSwitchToGpu) {
                Button(
                    onClick = onSwitchToGpu,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GyroColors.Primary,
                        contentColor = GyroColors.OnPrimary,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.player_render_backend_failed_switch),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.player_render_backend_failed_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.54f),
                    textAlign = TextAlign.Center,
                )
            }
            if (onOpenDiagnostics != null) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = onOpenDiagnostics,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.78f)),
                ) {
                    Icon(GyroIcons.Help, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.player_error_open_diagnostics),
                        maxLines = 1,
                        softWrap = false,
                    )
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
internal fun shouldOfferSoftwareRetry(
    hasActiveUri: Boolean,
    failureReason: PlaybackFailureReason?,
    hwdecCurrent: String,
    hwdecRequested: String,
    defaultHwdecMode: HwdecMode,
): Boolean {
    if (!hasActiveUri) return false
    val isNonDecoderFailure = when (failureReason) {
        is PlaybackFailureReason.FileNotFound,
        is PlaybackFailureReason.PermissionDenied,
        is PlaybackFailureReason.NetworkError,
        is PlaybackFailureReason.NothingToPlay,
        is PlaybackFailureReason.AudioOutputFailed,
        is PlaybackFailureReason.VideoOutputFailed -> true
        is PlaybackFailureReason.UnsupportedFormat,
        is PlaybackFailureReason.DemuxError,
        PlaybackFailureReason.Unknown,
        null -> false
    }
    if (isNonDecoderFailure) {
        return false
    }
    val current = hwdecCurrent.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) }
    val activeMode = current?.let(HwdecMode::fromRuntimeValue)
        ?: HwdecMode.fromRuntimeValue(hwdecRequested)
        ?: defaultHwdecMode
    return activeMode.isHardware
}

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

/**
 * 播放器底部字幕缺字提示的统一宿主。
 */
@Composable
fun BoxScope.PlayerTransientSnackbarHost(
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
    val missingFontMessage = if (fontSummary.isNotEmpty()) {
        stringResource(R.string.sub_missing_fonts_snackbar_fmt, fontSummary)
    } else {
        ""
    }
    val importActionLabel = stringResource(R.string.sub_missing_fonts_import_action)
    val importFontsState = rememberUpdatedState(onImportFonts)

    LaunchedEffect(missingFonts, hideChrome) {
        if (missingFonts.isEmpty() || missingFontMessage.isEmpty() || isPipLayout || hideChrome) {
            return@LaunchedEffect
        }
        val result = hostState.showSnackbar(
            message = missingFontMessage,
            actionLabel = importActionLabel,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) {
            importFontsState.value()
        }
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

