package dev.gyro.feature.player.component

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs

/**
 * Compact diagnostic overlay (StatsDiagnosticOverlay):
 * top-left persistent readout while controls are hidden, replacing the core readings of the mpv stats page 1.
 * Callers own insets for hiding the system status bar/notch.
 */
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
            info.sigPeak.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1fx", it) },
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
    val avText = String.format(Locale.US, "%+.1f ms", avSyncMs)
    val totalSyncTag = if (abs(totalAvSyncChangeSec) >= 0.001) {
        String.format(Locale.US, " · Tot %+.1fms", totalAvSyncChangeSec * 1000.0)
    } else {
        ""
    }
    val delayTag = if (abs(audioDelaySec) > 0.001) {
        String.format(Locale.US, " · Delay %+.0fms", audioDelaySec * 1000.0)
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
        if (effectiveFrontSec > 0.0) add(String.format(Locale.US, "+%.1fs", effectiveFrontSec))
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
                info.sigPeak.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1fx", it) },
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
    fontSize: TextUnit = 9.sp,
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

private fun pushSample(list: SnapshotStateList<Float>, value: Float) {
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

private fun fmt1(value: Double): String = String.format(Locale.US, "%.1f", value)

private fun fmt2(value: Double): String = String.format(Locale.US, "%.2f", value)

private fun fmtBitrate(bits: Long): String = when {
    bits >= 1_000_000L -> String.format(Locale.US, "%.1fM", bits / 1_000_000.0)
    bits >= 1_000L -> String.format(Locale.US, "%.0fK", bits / 1_000.0)
    else -> "--"
}

private fun fmtBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(Locale.US, "%.0f KB", bytes / 1_024.0)
    else -> "$bytes B"
}

@Composable
private fun DiagnosticGroup(
    title: String,
    fontSize: TextUnit = 9.sp,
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
    labelSp: TextUnit = 10.5.sp,
    valueSp: TextUnit = 11.5.sp,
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
