package dev.gyro.feature.player.component

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import dev.gyro.core.common.time.GyroClock
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerWindowLayout
import dev.gyro.feature.player.gesture.DoubleTapSide
import dev.gyro.feature.player.gesture.GestureHudState
import dev.gyro.feature.player.rememberPlayerWindowLayout
import dev.gyro.core.model.HwdecMode

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import dev.gyro.core.designsystem.theme.GyroMotion
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.time.formatDuration
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.feature.player.component.sheet.common.shortCodecName

private val LevelHudWidth = 168.dp
private val LevelHudExpandedHeight = 34.dp
private val LevelHudCompactHeight = 8.dp
internal const val LEVEL_HUD_COLLAPSE_DELAY_MS = 600L

internal enum class LevelHudKind { NONE, BRIGHTNESS, VOLUME }

internal data class LevelHudMorphState(
    val activeKind: LevelHudKind = LevelHudKind.NONE,
    val sessionStartMs: Long = 0L,
    val isCompact: Boolean = false
) {
    fun onHudUpdate(kind: LevelHudKind, nowMs: Long): LevelHudMorphState {
        if (kind == LevelHudKind.NONE) {
            // Keep isCompact during AnimatedVisibility exit fade-out so the pill never pops back open.
            return if (activeKind == LevelHudKind.NONE) this else copy(activeKind = LevelHudKind.NONE)
        }
        if (kind != activeKind) {
            return LevelHudMorphState(
                activeKind = kind,
                sessionStartMs = nowMs,
                isCompact = false
            )
        }
        val elapsedMs = (nowMs - sessionStartMs).coerceAtLeast(0L)
        val shouldCollapse = isCompact || elapsedMs >= LEVEL_HUD_COLLAPSE_DELAY_MS
        return if (shouldCollapse == isCompact) this else copy(isCompact = shouldCollapse)
    }
}

/**
 * Clean, lightweight HUD overlay:
 * 1. Top-center scrub time preview while dragging the progress bar（屏幕正上方统一时间预览）.
 * 2. Center floating capsule slider for Volume & Brightness（居中呈现，避开顶/底栏）.
 * 3. Top-center floating pill for 2.0x playback speed.
 * 4. YouTube-style side jump pills for Double-Tap.
 * Note: Seeking HUD directly reuses the bottom progress bar in PlayerControlsOverlay.
 */
@Composable
fun BoxScope.PlayerHudOverlay(
    hudState: GestureHudState,
    scrubState: PlayerScrubState,
    durationMs: () -> Long,
    modifier: Modifier = Modifier,
    windowLayout: PlayerWindowLayout = rememberPlayerWindowLayout(),
    clock: GyroClock = GyroClock.System,
) {
    val effectiveIsLandscape = windowLayout.isLandscape
    val landscapeHorizontalInset = windowLayout.landscapeHorizontalInset

    Box(modifier = modifier.fillMaxSize()) {
        // 0. Top-Center Scrub & Gesture Seek Time Preview（拖拽进度条或屏幕水平滑动快进/快退，屏幕正上方显示目标时间与偏差）
        var lastValidTargetMs by remember { mutableLongStateOf(0L) }
        val isSeeking = (scrubState.isActive && !scrubState.isPreciseSeeking) || hudState is GestureHudState.Seek
        val total = durationMs()
        if (isSeeking && total > 0L) {
            val liveMs = when {
                hudState is GestureHudState.Seek -> hudState.targetMs
                scrubState.isActive -> (scrubState.fraction * total).toLong().coerceIn(0L, total)
                else -> lastValidTargetMs
            }
            lastValidTargetMs = liveMs
        }

        AnimatedVisibility(
            visible = isSeeking && total > 0L,
            enter = fadeIn(animationSpec = tween(100)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
        ) {
            if (total > 0L) {
                ScrubTimePreview(
                    targetMs = lastValidTargetMs,
                    totalMs = total
                )
            }
        }

        // 1. 屏幕正上方两段式形态收窄药丸（音量 / 亮度 HUD：初现为纯白一体胶囊带图标，固定时间后收窄成 8dp 极细白条）
        var lastLevelHud by remember { mutableStateOf<GestureHudState?>(null) }
        var levelMorphState by remember { mutableStateOf(LevelHudMorphState()) }
        val currentLevelKind = when (hudState) {
            is GestureHudState.Brightness -> LevelHudKind.BRIGHTNESS
            is GestureHudState.Volume -> LevelHudKind.VOLUME
            else -> LevelHudKind.NONE
        }
        if (currentLevelKind != LevelHudKind.NONE) {
            lastLevelHud = hudState
        }
        SideEffect {
            val next = levelMorphState.onHudUpdate(
                kind = currentLevelKind,
                nowMs = clock.uptimeMs()
            )
            if (next != levelMorphState) {
                levelMorphState = next
            }
        }
        LaunchedEffect(currentLevelKind) {
            if (currentLevelKind != LevelHudKind.NONE) {
                delay(LEVEL_HUD_COLLAPSE_DELAY_MS)
                val next = levelMorphState.onHudUpdate(
                    kind = currentLevelKind,
                    nowMs = clock.uptimeMs()
                )
                if (next != levelMorphState) {
                    levelMorphState = next
                }
            }
        }

        AnimatedVisibility(
            visible = currentLevelKind != LevelHudKind.NONE,
            enter = fadeIn(animationSpec = tween(150)) + slideInVertically(animationSpec = tween(150)) { -it / 2 },
            exit = fadeOut(animationSpec = tween(250)) + slideOutVertically(animationSpec = tween(200)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
                .testTag("player_hud_level_pill")
        ) {
            when (val displayHud = lastLevelHud) {
                is GestureHudState.Brightness -> {
                    TopFillPillHud(
                        icon = GyroIcons.Brightness,
                        contentDescription = stringResource(R.string.cd_brightness),
                        ratio = displayHud.brightnessRatio,
                        isCompact = levelMorphState.isCompact
                    )
                }
                is GestureHudState.Volume -> {
                    val icon = when {
                        displayHud.percent <= 0 -> GyroIcons.VolumeMute
                        displayHud.percent <= 50 -> GyroIcons.VolumeLow
                        else -> GyroIcons.VolumeHigh
                    }
                    TopFillPillHud(
                        icon = icon,
                        contentDescription = stringResource(R.string.cd_volume),
                        ratio = displayHud.volumeRatio,
                        isCompact = levelMorphState.isCompact
                    )
                }
                else -> Unit
            }
        }

        // 2. Top-Center Speed Boost Capsule (Long-press 2.0x)
        AnimatedVisibility(
            visible = hudState is GestureHudState.Speed,
            enter = fadeIn(animationSpec = tween(150)) + slideInVertically(animationSpec = tween(150)) { -it / 2 },
            exit = fadeOut(animationSpec = tween(300)) + slideOutVertically(animationSpec = tween(300)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
        ) {
            val speedState = hudState as? GestureHudState.Speed
            if (speedState != null) {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .exteriorPillShadow()
                        .clip(CircleShape)
                        .background(GyroPlayer.Tokens.hudFill)
                        .border(0.5.dp, GyroPlayer.Tokens.hudBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = GyroIcons.FastForward,
                            contentDescription = stringResource(R.string.speed_title),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.hud_speed_indicator, speedState.speed),
                            style = TextStyle(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        )
                    }
                }
            }
        }

        // 2.5. 屏幕正上方切集指示胶囊（上下滑动直接切视频）
        AnimatedVisibility(
            visible = hudState is GestureHudState.SwitchVideo,
            enter = fadeIn(animationSpec = tween(150)) + slideInVertically(animationSpec = tween(150)) { -it / 2 },
            exit = fadeOut(animationSpec = tween(300)) + slideOutVertically(animationSpec = tween(300)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
        ) {
            val switchState = hudState as? GestureHudState.SwitchVideo
            if (switchState != null) {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .exteriorPillShadow()
                        .clip(CircleShape)
                        .background(GyroPlayer.Tokens.hudFill)
                        .border(0.5.dp, GyroPlayer.Tokens.hudBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (switchState.isNext) GyroIcons.SkipNext else GyroIcons.SkipPrevious,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = if (switchState.isNext) stringResource(R.string.cd_next_video) else stringResource(R.string.cd_prev_video),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 3. 纯透明双击快进/快退指示（无胶囊背景、无圆圈，仅保留纯净文字与箭头图标）
        val doubleTapState = hudState as? GestureHudState.DoubleTap
        val isDoubleTapLeft = doubleTapState?.side == DoubleTapSide.LEFT
        AnimatedVisibility(
            visible = doubleTapState != null,
            enter = fadeIn(animationSpec = tween(100)) + scaleIn(initialScale = 0.85f),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier
                .align(if (isDoubleTapLeft) Alignment.CenterStart else Alignment.CenterEnd)
                .then(
                    if (effectiveIsLandscape) {
                        Modifier.padding(horizontal = landscapeHorizontalInset + 64.dp)
                    } else {
                        Modifier
                            .displayCutoutPadding()
                            .padding(horizontal = 64.dp)
                    }
                )
        ) {
            if (doubleTapState != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (isDoubleTapLeft) GyroIcons.FastRewind else GyroIcons.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = stringResource(
                            if (isDoubleTapLeft) R.string.hud_rewind_seconds else R.string.hud_forward_seconds,
                            doubleTapState.seconds
                        ),
                        style = TextStyle(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFeatureSettings = "tnum",
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.90f),
                                blurRadius = 8f
                            )
                        )
                    )
                }
            }
        }
    }
}

/**
 * 屏幕正上方拖拽进度时间预览（纯净大字无胶囊，一眼看清，视野开阔通透）
 */
@Composable
private fun ScrubTimePreview(
    targetMs: Long,
    totalMs: Long
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            text = formatDuration(targetMs, padHours = true),
            style = TextStyle(
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                fontFeatureSettings = "tnum",
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.90f),
                    blurRadius = 12f
                )
            )
        )
        Text(
            text = " / " + formatDuration(totalMs, padHours = true),
            style = TextStyle(
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.70f),
                fontFeatureSettings = "tnum",
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.90f),
                    blurRadius = 12f
                )
            )
        )
    }
}

/**
 * 紧凑诊断浮层 (StatsDiagnosticOverlay)：
 * 控制层隐藏时常驻画面左上角，替代 mpv stats 页 1 的核心读数。
 * 需要遮蔽系统状态栏/刘海场景由调用方负责 insets。
 */
/** 紧凑诊断浮层 (StatsDiagnosticOverlay)：只读展示片源、解码渲染、音频同步与缓冲状态。 */
@Composable
fun StatsDiagnosticOverlay(
    fps: Double,
    droppedFrames: Long,
    hwdecMode: HwdecMode,
    modifier: Modifier = Modifier,
    decoderDroppedFrames: Long = 0L,
    voDroppedFrames: Long = 0L,
    mistimedFrames: Long = 0L,
    voDelayedFrames: Long = 0L,
    avSyncSec: Double = 0.0,
    totalAvSyncChangeSec: Double = 0.0,
    audioDelaySec: Double = 0.0,
    displayFps: Double = 0.0,
    bitrate: Long = 0L,
    hdrLabel: String? = null,
    sourceWidth: Int = 0,
    sourceHeight: Int = 0,
    sourceFrameRate: Float = 0f,
    estimatedDisplayFps: Double = 0.0,
    containerFps: Double = 0.0,
    vsyncRatio: Double = 0.0,
    audioBitrate: Long = 0L,
    hwdecCurrent: String = "",
    mediaInfo: MediaInfo? = null,
    mediaTitle: String = "",
    speed: Float = 1f,
    deband: Boolean = false,
    shaderLabel: String = "",
    audioPassthrough: Boolean = false,
    cacheDurationSec: Double = 0.0,
    cacheForwardBytes: Long = 0L,
    cacheTotalBytes: Long = 0L,
    cacheSpeedBytesPerSec: Long = 0L,
    bufferAheadSec: Double? = null,
    isLandscape: Boolean = false,
    subtitleSummary: String = "",
    sourceTypeLabel: String = "",
    onDismiss: (() -> Unit)? = null,
) {
    var copiedRecently by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1500)
            copiedRecently = false
        }
    }

    val bitrateHistory = remember { mutableStateListOf<Float>() }
    val latestBitrate by rememberUpdatedState(bitrate)

    LaunchedEffect(Unit) {
        while (isActive) {
            delay(1000)
            pushSample(bitrateHistory, latestBitrate.toFloat())
        }
    }

    // Derive deduplicated display strings once for both UI and copy-to-clipboard.
    val normRes: (String?) -> String? = { raw ->
        raw?.trim()?.replace(" x ", "×")?.replace(" × ", "×")?.takeIf { it.isNotBlank() }
    }
    val inResText = normRes(mediaInfo?.videoResolution)
        ?: if (sourceWidth > 0 && sourceHeight > 0) "${sourceWidth}×${sourceHeight}" else null
    val outResText = normRes(mediaInfo?.videoOutResolution)?.takeIf { it != inResText }
    val resDisplay = when {
        inResText != null && outResText != null -> "$inResText → $outResText"
        else -> inResText
    }

    val vCodec = mediaInfo?.videoCodec?.takeIf { it.isNotBlank() }?.let { shortCodecName(it) }
    val codecLine = listOfNotNull(vCodec, resDisplay).joinToString(" · ")

    val decBase = when (hwdecMode) {
        HwdecMode.HARDWARE_DIRECT -> "HW"
        HwdecMode.HARDWARE_COPY -> "HW Copy"
        HwdecMode.SOFTWARE -> "SW"
    }
    val hwTag = hwdecCurrent.trim().takeIf { it.isNotBlank() && !it.equals("no", ignoreCase = true) }
    val voTag = mediaInfo?.currentVo?.takeIf { it.isNotBlank() }
    val decMain = if (hwTag != null) "$decBase ($hwTag)" else decBase
    val decLine = listOfNotNull(decMain, voTag?.let { "VO $it" }).joinToString(" · ")

    val fmtLine = mediaInfo?.let { info ->
        val swFmt = info.pixelFormat.takeIf { fmt ->
            fmt.isNotBlank() &&
                !fmt.equals(hwTag, ignoreCase = true) &&
                !fmt.equals("mediacodec", ignoreCase = true) &&
                !fmt.equals("mediacodec-copy", ignoreCase = true)
        }
        val hwFmt = info.hwPixelFormat.takeIf { it.isNotBlank() && it != swFmt }
        listOfNotNull(swFmt, hwFmt?.let { "hw:$it" }).joinToString(" · ")
    }.orEmpty()

    val colorLine = mediaInfo?.let { info ->
        listOfNotNull(
            info.colorSpace.takeIf { it.isNotBlank() },
            info.colorPrimaries.takeIf { it.isNotBlank() && it != info.colorSpace },
            info.colorGamma.takeIf { it.isNotBlank() },
            info.colorLevels.takeIf { it.isNotBlank() },
            info.sigPeak.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1fx", it) },
        ).joinToString(" · ")
    }.orEmpty()

    val targetFps = when {
        containerFps > 0.0 -> containerFps
        sourceFrameRate > 0f -> sourceFrameRate.toDouble()
        else -> 0.0
    }
    val fpsBase = when {
        fps > 0 && targetFps > 0.0 -> "${fmt1(fps)} / ${fmt2(targetFps)}"
        fps > 0 -> fmt1(fps)
        else -> "--"
    }
    val vsyncTag = if (vsyncRatio > 0.0) " · ×${fmt2(vsyncRatio)}" else ""
    val fpsFullLine = "$fpsBase$vsyncTag"

    val dropParts = buildList {
        if (decoderDroppedFrames > 0L || voDroppedFrames > 0L) {
            add("$droppedFrames (VO $voDroppedFrames / DEC $decoderDroppedFrames)")
        } else {
            add(droppedFrames.toString())
        }
        if (mistimedFrames > 0L) add("Mis $mistimedFrames")
        if (voDelayedFrames > 0L) add("Del $voDelayedFrames")
    }
    val dropLine = dropParts.joinToString(" · ")
    val effectiveBitrate = if (bitrate > 0L) bitrate else (mediaInfo?.videoBitrate ?: 0L)

    val fxParts = buildList {
        if (shaderLabel.isNotBlank()) add(shaderLabel)
        if (deband) add("Deband")
        if (abs(speed - 1f) >= 0.01f) add("${fmt2(speed.toDouble()).trimEnd('0').trimEnd('.')}x")
    }
    val fxLine = fxParts.joinToString(" · ")

    val aCodec = mediaInfo?.audioCodec?.takeIf { it.isNotBlank() }?.let { shortCodecName(it) }
    val aChannels = mediaInfo?.audioChannels?.takeIf { it.isNotBlank() }
    val aSampleRate = mediaInfo?.takeIf { it.audioSampleRate > 0L }?.formattedSampleRate
    val aFmt = mediaInfo?.audioFormat?.takeIf { it.isNotBlank() }
    val aBitrate = if (audioBitrate > 0L) audioBitrate else (mediaInfo?.audioBitrate ?: 0L)
    val aRateStr = if (aBitrate > 0L) fmtBitrate(aBitrate) else null
    val aPass = if (audioPassthrough) "Passthrough" else null
    val audioHudLine = listOfNotNull(aCodec, aChannels, aSampleRate, aRateStr, aPass).joinToString(" · ")
    val audioFullLine = listOfNotNull(aCodec, aChannels, aSampleRate, aFmt, aPass).joinToString(" · ")

    val aoDriver = mediaInfo?.audioOutputDriver?.takeIf { it.isNotBlank() }?.uppercase()
    val aoLine = listOfNotNull(aoDriver, aRateStr).joinToString(" · ")

    val avSyncMs = avSyncSec * 1000.0
    val avText = String.format(java.util.Locale.US, "%+.1f ms", avSyncMs)
    val totalSyncTag = if (abs(totalAvSyncChangeSec) >= 0.001) {
        String.format(java.util.Locale.US, " · Tot %+.1fms", totalAvSyncChangeSec * 1000.0)
    } else {
        ""
    }
    val delayTag = if (abs(audioDelaySec) > 0.001) {
        String.format(java.util.Locale.US, " · Delay %+.0fms", audioDelaySec * 1000.0)
    } else {
        ""
    }
    val avHudLine = "$avText$delayTag"
    val avFullLine = "$avText$totalSyncTag$delayTag"

    val effectiveFrontSec = when {
        cacheDurationSec > 0.0 -> cacheDurationSec
        bufferAheadSec != null && bufferAheadSec > 0.0 -> bufferAheadSec
        else -> 0.0
    }
    val frontLine = buildList {
        if (effectiveFrontSec > 0.0) add(String.format(java.util.Locale.US, "+%.1fs", effectiveFrontSec))
        if (cacheForwardBytes > 0L) add(fmtBytes(cacheForwardBytes))
        if (cacheSpeedBytesPerSec > 0L) add("${fmtBytes(cacheSpeedBytesPerSec)}/s")
    }.joinToString(" · ")
    val prevLine = if (cacheTotalBytes > 0L) {
        val prevBytes = (cacheTotalBytes - cacheForwardBytes).coerceAtLeast(0L)
        "${fmtBytes(prevBytes)} / Tot ${fmtBytes(cacheTotalBytes)}"
    } else {
        ""
    }
    val dispLine = if (displayFps > 0.0) {
        if (estimatedDisplayFps > 0.0) {
            "${fmt1(estimatedDisplayFps)} / ${fmt1(displayFps)} Hz"
        } else {
            "${fmt1(displayFps)} Hz"
        }
    } else {
        ""
    }

    val containerText = mediaInfo?.containerFormat?.substringBefore(',')?.trim()?.uppercase()?.takeIf { it.isNotBlank() }
    val containerShort = when (containerText) {
        "MATROSKA" -> "MKV"
        "QUICKTIME" -> "MOV"
        else -> containerText
    }
    val demuxerText = mediaInfo?.demuxerName?.takeIf {
        it.isNotBlank() && !it.equals(containerText, ignoreCase = true)
    }
    val containerHudBadge = containerShort ?: demuxerText
    val containerFullBadge = when {
        containerText != null && demuxerText != null -> "$containerText ($demuxerText)"
        else -> containerText ?: demuxerText
    }
    val sizeText = mediaInfo?.takeIf { it.fileSize > 0L }?.formattedFileSize
    val hdrBadge = hdrLabel?.takeIf { it.isNotBlank() } ?: if (sourceHeight > 0) "SDR" else null
    val hudColorLine = if (!hdrLabel.isNullOrBlank()) {
        mediaInfo?.let { info ->
            val primaries = info.colorPrimaries.takeIf { it.isNotBlank() }
            val space = info.colorSpace.takeIf { it.isNotBlank() }
                ?.takeIf { primaries == null || !it.startsWith(primaries, ignoreCase = true) }
            listOfNotNull(
                primaries ?: space,
                info.colorGamma.takeIf { it.isNotBlank() },
                info.sigPeak.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1fx", it) },
            ).joinToString(" · ")
        }.orEmpty()
    } else {
        ""
    }

    val labelSp = 10.5.sp
    val valueSp = 11.5.sp
    val groupSp = 9.sp
    val labelWidth = 40.dp

    @Composable
    fun VideoSection() {
        DiagnosticGroup("VIDEO", fontSize = groupSp)
        if (codecLine.isNotBlank()) DiagnosticRow("CODEC", codecLine, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        DiagnosticRow("DEC", decLine, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        if (hudColorLine.isNotBlank()) DiagnosticRow("COLOR", hudColorLine, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        DiagnosticRow("FPS", fpsBase, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        DiagnosticRow(
            label = "DROP",
            value = dropLine,
            valueColor = if (droppedFrames > 0L || mistimedFrames > 0L) {
                GyroColors.AccentOrange
            } else {
                Color.White.copy(alpha = 0.72f)
            },
            labelSp = labelSp,
            valueSp = valueSp,
            labelWidth = labelWidth,
        )
        DiagnosticRow("RATE", fmtBitrate(effectiveBitrate), spark = bitrateHistory, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        if (fxLine.isNotBlank()) {
            DiagnosticRow("FX", fxLine, valueColor = GyroColors.PrimaryLight, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        }
    }

    @Composable
    fun AudioSyncSection() {
        DiagnosticGroup("AUDIO / SYNC", fontSize = groupSp)
        if (audioHudLine.isNotBlank()) DiagnosticRow("AUDIO", audioHudLine, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        DiagnosticRow(
            label = "A-V",
            value = avHudLine,
            valueColor = if (abs(avSyncMs) > 40.0) GyroColors.AccentOrange else Color.White,
            labelSp = labelSp,
            valueSp = valueSp,
            labelWidth = labelWidth,
        )
    }

    @Composable
    fun CacheSection() {
        if (frontLine.isNotBlank()) {
            DiagnosticGroup("CACHE", fontSize = groupSp)
            DiagnosticRow("FRONT", frontLine, labelSp = labelSp, valueSp = valueSp, labelWidth = labelWidth)
        }
    }

    // Pure touch-through telemetry HUD: Material3 Surface attaches `.pointerInput(Unit) {}` and
    // blocks touches underneath, so use a plain clipped Column so taps, double-taps, and
    // brightness/volume/seek swipes pass straight through to the player.
    // Only the top-right Copy and Close buttons consume taps.
    Column(
        modifier = modifier
            .widthIn(
                min = if (isLandscape) 380.dp else 264.dp,
                max = if (isLandscape) 468.dp else 356.dp,
            )
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.68f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (sourceTypeLabel.isNotBlank()) StatHeaderPill(text = sourceTypeLabel, fontSize = 9.5.sp)
                    if (!containerHudBadge.isNullOrBlank()) StatHeaderPill(text = containerHudBadge, fontSize = 9.5.sp)
                    if (!sizeText.isNullOrBlank()) StatHeaderPill(text = sizeText, fontSize = 9.5.sp)
                    if (!hdrBadge.isNullOrBlank()) {
                        StatHeaderPill(
                            text = hdrBadge,
                            fontSize = 9.5.sp,
                            accent = !hdrLabel.isNullOrBlank(),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    StatActionIcon(
                        icon = if (copiedRecently) GyroIcons.Check else GyroIcons.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        tint = if (copiedRecently) GyroColors.AccentGreenStrong else Color.White.copy(alpha = 0.8f),
                        onClick = {
                            val report = buildStatsReport(
                                title = mediaTitle.ifBlank { mediaInfo?.title.orEmpty() },
                                sourceType = sourceTypeLabel,
                                container = containerFullBadge.orEmpty(),
                                size = sizeText.orEmpty(),
                                hdr = hdrBadge.orEmpty(),
                                codec = codecLine,
                                dec = decLine,
                                fmt = fmtLine,
                                color = colorLine,
                                fps = fpsFullLine,
                                drop = dropLine,
                                bitrate = fmtBitrate(effectiveBitrate),
                                fx = fxLine,
                                audio = audioFullLine,
                                ao = aoLine,
                                avSync = avFullLine,
                                sub = subtitleSummary,
                                disp = dispLine,
                                front = frontLine,
                                prev = prevLine,
                            )
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Gyro Stats", report))
                            copiedRecently = true
                        },
                    )
                    if (onDismiss != null) {
                        StatActionIcon(
                            icon = GyroIcons.Close,
                            contentDescription = stringResource(R.string.action_close),
                            onClick = onDismiss,
                        )
                    }
                }
            }

            if (isLandscape) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) { VideoSection() }
                    Column(modifier = Modifier.weight(1f)) {
                        AudioSyncSection()
                        CacheSection()
                    }
                }
            } else {
                VideoSection()
                AudioSyncSection()
                CacheSection()
            }
    }
}

@Composable
private fun StatActionIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = Color.White.copy(alpha = 0.78f),
    containerAlpha: Float = 0.08f,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = containerAlpha))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(13.dp),
        )
    }
}

@Composable
private fun StatHeaderPill(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit = 9.sp,
    accent: Boolean = false,
) {
    Text(
        text = text,
        fontSize = fontSize,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        color = if (accent) GyroColors.Primary else Color.White.copy(alpha = 0.88f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(
                if (accent) GyroColors.Primary.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.11f)
            )
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
    )
}

private fun buildStatsReport(
    title: String,
    sourceType: String,
    container: String,
    size: String,
    hdr: String,
    codec: String,
    dec: String,
    fmt: String,
    color: String,
    fps: String,
    drop: String,
    bitrate: String,
    fx: String,
    audio: String,
    ao: String,
    avSync: String,
    sub: String,
    disp: String,
    front: String,
    prev: String,
): String = buildString {
    if (title.isNotBlank()) appendLine("Title: $title")
    val meta = listOf(sourceType, container, size, hdr).filter { it.isNotBlank() }.joinToString(" · ")
    if (meta.isNotBlank()) appendLine("Source: $meta")
    if (codec.isNotBlank()) appendLine("Codec: $codec")
    appendLine("Decode: $dec")
    if (fmt.isNotBlank()) appendLine("Format: $fmt")
    if (color.isNotBlank()) appendLine("Color: $color")
    appendLine("FPS: $fps")
    appendLine("Drop: $drop")
    appendLine("Rate: $bitrate")
    if (fx.isNotBlank()) appendLine("FX: $fx")
    if (audio.isNotBlank()) appendLine("Audio: $audio")
    if (ao.isNotBlank()) appendLine("AO: $ao")
    appendLine("A-V: $avSync")
    if (sub.isNotBlank()) appendLine("Sub: $sub")
    if (disp.isNotBlank()) appendLine("Disp: $disp")
    if (front.isNotBlank()) appendLine("Front: $front")
    if (prev.isNotBlank()) appendLine("Prev: $prev")
}.trimEnd()

private const val SPARK_CAPACITY = 60

private fun pushSample(list: androidx.compose.runtime.snapshots.SnapshotStateList<Float>, value: Float) {
    list.add(value)
    if (list.size > SPARK_CAPACITY) list.removeAt(0)
}

/**
 * A 60-sample sparkline: no axes, no labels, because there is no room and nothing to read off it
 * except shape. Flat line means steady, a dip means the thing actually happened.
 */
@Composable
private fun Sparkline(values: List<Float>, modifier: Modifier = Modifier) {
    if (values.size < 2) {
        Spacer(modifier)
        return
    }
    val minValue = values.min()
    val maxValue = values.max()
    val span = (maxValue - minValue).coerceAtLeast(0.001f)
    val lineColor = GyroColors.Primary
    Canvas(modifier) {
        val step = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = index * step
            val y = size.height - ((value - minValue) / span) * size.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = lineColor, style = Stroke(width = 1.2.dp.toPx()))
    }
}

private fun fmt1(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)

private fun fmt2(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)

private fun fmtBitrate(bits: Long): String = when {
    bits >= 1_000_000L -> String.format(java.util.Locale.US, "%.1fM", bits / 1_000_000.0)
    bits >= 1_000L -> String.format(java.util.Locale.US, "%.0fK", bits / 1_000.0)
    else -> "--"
}

private fun fmtBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1_024.0)
    else -> "$bytes B"
}

@Composable
private fun DiagnosticGroup(
    title: String,
    fontSize: androidx.compose.ui.unit.TextUnit = 9.sp,
) {
    Text(
        text = title,
        style = TextStyle(
            fontSize = fontSize,
            lineHeight = fontSize * 1.15f,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.44f),
            letterSpacing = 0.8.sp,
        ),
        modifier = Modifier.padding(top = 3.dp, bottom = 0.5.dp)
    )
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    valueColor: Color = Color.White,
    spark: List<Float>? = null,
    labelSp: androidx.compose.ui.unit.TextUnit = 10.5.sp,
    valueSp: androidx.compose.ui.unit.TextUnit = 11.5.sp,
    labelWidth: Dp = 40.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 0.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontSize = labelSp,
                lineHeight = valueSp * 1.15f,
                fontFamily = FontFamily.Monospace,
                color = Color.White.copy(alpha = 0.56f),
            ),
            modifier = Modifier.width(labelWidth),
        )
        Text(
            text = value,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontSize = valueSp,
                lineHeight = valueSp * 1.15f,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = valueColor,
                fontFeatureSettings = "tnum",
            ),
            modifier = Modifier.weight(1f),
        )
        if (spark != null) {
            Sparkline(
                values = spark,
                modifier = Modifier
                    .width(48.dp)
                    .height(12.dp),
            )
        }
    }
}

/**
 * 屏幕正上方一体式纯白填充药丸 HUD (TopFillPillHud)：
 * 整颗药丸直接从左到右做纯白实心填充，利用像素级裁剪让图标在白底上自动反转为深墨色；
 * 持续调节时平滑收窄为极细纯白胶囊条并淡出图标，减少观影遮挡。
 */
@Composable
internal fun TopFillPillHud(
    icon: ImageVector,
    contentDescription: String,
    ratio: Float,
    modifier: Modifier = Modifier,
    isCompact: Boolean = false
) {
    val clampedRatio = ratio.coerceIn(0f, 1f)
    val animatedRatio by animateFloatAsState(
        targetValue = clampedRatio,
        animationSpec = GyroMotion.fastEffectsFloatSpec,
        label = "hudRatio"
    )
    val animatedHeight by animateDpAsState(
        targetValue = if (isCompact) LevelHudCompactHeight else LevelHudExpandedHeight,
        animationSpec = GyroMotion.defaultSpatialSpec(),
        label = "hudHeight"
    )
    val iconAlpha by animateFloatAsState(
        targetValue = if (isCompact) 0f else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "hudIconAlpha"
    )
    val a11yDescription = "$contentDescription ${(clampedRatio * 100f).roundToInt()}%"

    Box(
        modifier = modifier
            .width(LevelHudWidth)
            .height(LevelHudExpandedHeight)
            .semantics(mergeDescendants = true) {
                this.contentDescription = a11yDescription
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(animatedHeight)
                .exteriorPillShadow()
                .clip(CircleShape)
                .background(GyroPlayer.Tokens.hudFill)
        ) {
            if (iconAlpha > 0.01f) {
                PillHudIconOverlay(
                    icon = icon,
                    tint = Color.White,
                    alpha = iconAlpha
                )
            }

            // 填充与反色层：按比例裁剪为纯白实心，内部的深墨色图标随进度条扫过自动无缝反色
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clearAndSetSemantics {}
                    .drawWithContent {
                        val fillWidth = size.width * animatedRatio
                        if (fillWidth > 0f) {
                            clipRect(right = fillWidth) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                    .background(Color.White)
            ) {
                if (iconAlpha > 0.01f) {
                    PillHudIconOverlay(
                        icon = icon,
                        tint = GyroPlayer.Tokens.hudInvertedInk,
                        alpha = iconAlpha
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(0.5.dp, GyroPlayer.Tokens.hudBorder, CircleShape)
            )
        }
    }
}

private fun Modifier.exteriorPillShadow(
    blurRadius: Dp = 10.dp,
    offsetY: Dp = 2.dp,
    color: Color = Color.Black.copy(alpha = 0.24f)
): Modifier = drawWithCache {
    val radius = size.height / 2f
    val cornerRadius = CornerRadius(radius, radius)
    val pillPath = Path().apply {
        addRoundRect(RoundRect(Rect(Offset.Zero, size), cornerRadius))
    }
    val blurPx = blurRadius.toPx()
    val offsetYPx = offsetY.toPx()
    // 模糊阴影只能落在平台 Paint 上（Compose 的 Paint 没有 maskFilter），
    // 因此这里直接用框架 Paint 绘制，不再走 asFrameworkPaint 转换。
    val shadowColorArgb = color.toArgb()
    val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        // 显式 this：不加会被解析成外层 Composable 参数里的 val color。
        this.color = shadowColorArgb
        if (blurPx > 0f) {
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
    }
    onDrawBehind {
        clipPath(pillPath, clipOp = ClipOp.Difference) {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRoundRect(
                    0f,
                    offsetYPx,
                    size.width,
                    size.height + offsetYPx,
                    radius,
                    radius,
                    shadowPaint
                )
            }
        }
    }
}

@Composable
private fun PillHudIconOverlay(
    icon: ImageVector,
    tint: Color,
    alpha: Float
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .requiredSize(18.dp)
                .graphicsLayer {
                    this.alpha = alpha
                    val scale = 0.72f + 0.28f * alpha
                    scaleX = scale
                    scaleY = scale
                }
        )
    }
}
