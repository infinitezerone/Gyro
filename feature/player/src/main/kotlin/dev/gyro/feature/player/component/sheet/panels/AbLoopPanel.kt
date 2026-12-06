package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import kotlin.math.min
import kotlin.math.max

private enum class AbFocusPoint { A, B }

/**
 * 「A-B 循环」专注二级页：
 * - 顶部全片可视化区间条实时高亮 A–B 段与当前播放头；
 * - 保持播放不自动暂停，支持边看边一键「设 A / 设 B」实时打点；
 * - 点击 A/B 焦点卡可切换微调目标并跳转至该点，下方提供 ±1s 步进；
 * - 顶栏右侧提供一键「清除」。
 */
@Composable
internal fun AbLoopSubPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val padHours = durationMs >= 3_600_000L
    val currentMs = state.currentTimePosMs.coerceAtLeast(0L)
    val aMs = if (state.abLoopASeconds >= 0) (state.abLoopASeconds * 1000.0).toLong() else -1L
    val bMs = if (state.abLoopBSeconds >= 0) (state.abLoopBSeconds * 1000.0).toLong() else -1L
    val hasPointA = aMs >= 0L
    val hasPointB = bMs >= 0L

    var focusedPoint by rememberSaveable { mutableStateOf(AbFocusPoint.A) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        GyroSettingsGroup {
            // 1. 全片可视化时间条（A–B 区间 + 当前播放头）
            AbLoopTimelineBar(
                durationMs = durationMs,
                currentMs = currentMs,
                aMs = aMs,
                bMs = bMs,
                padHours = padHours,
            )

            // 2. 并排 A 点 / B 点焦点卡
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AbLoopPointCard(
                    title = stringResource(R.string.ab_loop_point_a),
                    timeText = if (hasPointA) formatDuration(aMs, padHours = padHours) else stringResource(R.string.ab_loop_unset),
                    focused = focusedPoint == AbFocusPoint.A,
                    active = hasPointA,
                    onClick = {
                        focusedPoint = AbFocusPoint.A
                        if (hasPointA) callbacks.onSeekToMs(aMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                AbLoopPointCard(
                    title = stringResource(R.string.ab_loop_point_b),
                    timeText = if (hasPointB) formatDuration(bMs, padHours = padHours) else stringResource(R.string.ab_loop_unset),
                    focused = focusedPoint == AbFocusPoint.B,
                    active = hasPointB,
                    onClick = {
                        focusedPoint = AbFocusPoint.B
                        if (hasPointB) callbacks.onSeekToMs(bMs)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // 3. 边看边打点动作行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroChip(
                    label = stringResource(R.string.ab_loop_mark_a),
                    selected = hasPointA,
                    onClick = {
                        focusedPoint = AbFocusPoint.A
                        callbacks.onSetAbLoopA(currentMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                GyroChip(
                    label = stringResource(R.string.ab_loop_mark_b),
                    selected = hasPointB,
                    onClick = {
                        focusedPoint = AbFocusPoint.B
                        callbacks.onSetAbLoopB(currentMs)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            val focusedMs = if (focusedPoint == AbFocusPoint.A) aMs else bMs
            if (focusedMs >= 0L) {
                GyroGroupDivider(insetStart = GyroDimens.ContentInset, insetEnd = GyroDimens.ContentInset)
                AbLoopNudgeRow(
                    label = stringResource(
                        if (focusedPoint == AbFocusPoint.A) R.string.ab_loop_adjust_a else R.string.ab_loop_adjust_b,
                    ),
                    onMinus1s = {
                        val next = (focusedMs - 1_000L).coerceAtLeast(0L)
                        if (focusedPoint == AbFocusPoint.A) callbacks.onSetAbLoopA(next) else callbacks.onSetAbLoopB(next)
                        callbacks.onSeekToMs(next)
                    },
                    onPlus1s = {
                        val maxMs = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val next = (focusedMs + 1_000L).coerceAtMost(maxMs)
                        if (focusedPoint == AbFocusPoint.A) callbacks.onSetAbLoopA(next) else callbacks.onSetAbLoopB(next)
                        callbacks.onSeekToMs(next)
                    },
                )
            }
        }

        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.ab_loop_open_gallery),
                subtitle = stringResource(R.string.ab_loop_open_gallery_desc),
                icon = GyroIcons.Movie,
                onClick = callbacks.onOpenPreciseSeekingGallery,
            )
        }
    }
}

@Composable
private fun AbLoopTimelineBar(
    durationMs: Long,
    currentMs: Long,
    aMs: Long,
    bMs: Long,
    padHours: Boolean,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val trackColor = GyroColors.PanelTrack
    val highlightColor = GyroColors.Primary
    val markerColor = GyroColors.PrimaryLight
    val playheadColor = GyroColors.TextPrimary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = GyroDimens.ContentInset, end = GyroDimens.ContentInset, top = 14.dp, bottom = 10.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp),
        ) {
            val trackHeight = 4.dp.toPx()
            val trackTop = (size.height - trackHeight) / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )

            if (durationMs > 0L) {
                if (aMs >= 0L && bMs >= 0L) {
                    val startFrac = (min(aMs, bMs).toFloat() / safeDuration).coerceIn(0f, 1f)
                    val endFrac = (max(aMs, bMs).toFloat() / safeDuration).coerceIn(0f, 1f)
                    val x1 = startFrac * size.width
                    val x2 = endFrac * size.width
                    drawRoundRect(
                        color = highlightColor,
                        topLeft = Offset(x1, trackTop),
                        size = Size((x2 - x1).coerceAtLeast(trackHeight), trackHeight),
                        cornerRadius = corner,
                    )
                }

                if (aMs >= 0L) {
                    val ax = (aMs.toFloat() / safeDuration).coerceIn(0f, 1f) * size.width
                    drawCircle(color = markerColor, radius = 4.5.dp.toPx(), center = Offset(ax, size.height / 2f))
                }
                if (bMs >= 0L) {
                    val bx = (bMs.toFloat() / safeDuration).coerceIn(0f, 1f) * size.width
                    drawCircle(color = markerColor, radius = 4.5.dp.toPx(), center = Offset(bx, size.height / 2f))
                }

                val px = (currentMs.toFloat() / safeDuration).coerceIn(0f, 1f) * size.width
                val headWidth = 2.5.dp.toPx()
                val headHeight = 14.dp.toPx()
                drawRoundRect(
                    color = playheadColor,
                    topLeft = Offset((px - headWidth / 2f).coerceIn(0f, size.width - headWidth), (size.height - headHeight) / 2f),
                    size = Size(headWidth, headHeight),
                    cornerRadius = CornerRadius(headWidth / 2f, headWidth / 2f),
                )
            }
        }

        val loopSpanText = if (aMs >= 0L && bMs > aMs) {
            stringResource(PlayerR.string.ab_loop_duration_fmt, formatDuration(bMs - aMs, padHours = padHours))
        } else {
            null
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatDuration(0L, padHours = padHours),
                fontSize = 11.sp,
                color = GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            if (loopSpanText != null) {
                Text(
                    text = loopSpanText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.PrimaryLight,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Text(
                text = formatDuration(durationMs, padHours = padHours),
                fontSize = 11.sp,
                color = GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun AbLoopPointCard(
    title: String,
    timeText: String,
    focused: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (focused) GyroColors.Primary.copy(alpha = 0.14f) else GyroColors.SurfaceVariant,
        border = if (focused) BorderStroke(1.dp, GyroColors.PrimaryLight) else null,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 11.sp,
                color = if (focused) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            )
            Text(
                text = timeText,
                fontSize = 14.sp,
                fontWeight = if (active || focused) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) GyroColors.TextPrimary else GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun AbLoopNudgeRow(
    label: String,
    onMinus1s: () -> Unit,
    onPlus1s: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = GyroColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        GyroChip(
            label = stringResource(R.string.ab_loop_step_minus_1s),
            selected = false,
            onClick = onMinus1s,
        )
        GyroChip(
            label = stringResource(R.string.ab_loop_step_plus_1s),
            selected = false,
            onClick = onPlus1s,
        )
    }
}
