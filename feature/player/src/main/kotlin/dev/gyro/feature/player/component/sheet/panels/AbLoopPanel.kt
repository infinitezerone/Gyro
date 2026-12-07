package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import dev.gyro.feature.player.component.sheet.common.RangeEndpoint
import dev.gyro.feature.player.component.sheet.common.RangeEndpointCard
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing
import dev.gyro.feature.player.component.sheet.common.VideoRangeSlider

/**
 * 「A-B 循环」专注二级页：
 * - 复用 [VideoRangeSlider] 与 [RangeEndpointCard]，时间条支持直接拖动或点选调整当前焦点端点（松手 seek）；
 * - 保持正常播放不自动暂停，支持边看边一键「设 A / 设 B」实时打点；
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

    var focusedPoint by rememberSaveable { mutableStateOf(RangeEndpoint.START) }
    var dragPreviewMs by remember { mutableStateOf<Long?>(null) }

    val displayAMs = if (focusedPoint == RangeEndpoint.START && dragPreviewMs != null) {
        dragPreviewMs!!
    } else {
        aMs
    }
    val displayBMs = if (focusedPoint == RangeEndpoint.END && dragPreviewMs != null) {
        dragPreviewMs!!
    } else {
        bMs
    }
    val focusedValueMs = when (focusedPoint) {
        RangeEndpoint.START -> if (hasPointA) aMs else currentMs
        RangeEndpoint.END -> if (hasPointB) bMs else currentMs
    }
    val loopSpanText = if (displayAMs >= 0L && displayBMs > displayAMs) {
        stringResource(PlayerR.string.ab_loop_duration_fmt, formatDuration(displayBMs - displayAMs, padHours = padHours))
    } else {
        null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        GyroSettingsGroup {
            // 1. 并排 A 点 / B 点焦点卡
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = GyroDimens.ContentInset, end = GyroDimens.ContentInset, top = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RangeEndpointCard(
                    label = stringResource(R.string.ab_loop_point_a),
                    timeText = if (displayAMs >= 0L) formatDuration(displayAMs, padHours = padHours) else stringResource(R.string.ab_loop_unset),
                    focused = focusedPoint == RangeEndpoint.START,
                    hasValue = displayAMs >= 0L,
                    onClick = {
                        focusedPoint = RangeEndpoint.START
                        if (hasPointA) callbacks.onSeekToMs(aMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                RangeEndpointCard(
                    label = stringResource(R.string.ab_loop_point_b),
                    timeText = if (displayBMs >= 0L) formatDuration(displayBMs, padHours = padHours) else stringResource(R.string.ab_loop_unset),
                    focused = focusedPoint == RangeEndpoint.END,
                    hasValue = displayBMs >= 0L,
                    onClick = {
                        focusedPoint = RangeEndpoint.END
                        if (hasPointB) callbacks.onSeekToMs(bMs)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // 2. 可拖动全片区间条（实时打点高亮 + 拖动/点按调焦点端点，松手 seek）
            VideoRangeSlider(
                windowStartMs = 0L,
                windowEndMs = durationMs,
                rangeStartMs = aMs.takeIf { it >= 0L },
                rangeEndMs = bMs.takeIf { it >= 0L },
                focusedEndpoint = focusedPoint,
                focusedValueMs = focusedValueMs,
                playheadMs = currentMs,
                centerCaption = loopSpanText,
                padHours = padHours,
                enabled = durationMs > 0L,
                onDragPreviewMs = { dragPreviewMs = it },
                onCommitMs = { releasedMs ->
                    val accepted = if (focusedPoint == RangeEndpoint.START) {
                        callbacks.onSetAbLoopA(releasedMs)
                    } else {
                        callbacks.onSetAbLoopB(releasedMs)
                    }
                    if (accepted) {
                        callbacks.onSeekToMs(releasedMs)
                    }
                    accepted
                },
            )

            // 3. 边看边打点动作行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = GyroDimens.ContentInset, end = GyroDimens.ContentInset, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroChip(
                    label = stringResource(R.string.ab_loop_mark_a),
                    selected = hasPointA,
                    onClick = {
                        focusedPoint = RangeEndpoint.START
                        callbacks.onSetAbLoopA(currentMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                GyroChip(
                    label = stringResource(R.string.ab_loop_mark_b),
                    selected = hasPointB,
                    onClick = {
                        focusedPoint = RangeEndpoint.END
                        callbacks.onSetAbLoopB(currentMs)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            val focusedMs = if (focusedPoint == RangeEndpoint.START) aMs else bMs
            if (focusedMs >= 0L) {
                GyroGroupDivider(insetStart = GyroDimens.ContentInset, insetEnd = GyroDimens.ContentInset)
                AbLoopNudgeRow(
                    label = stringResource(
                        if (focusedPoint == RangeEndpoint.START) R.string.ab_loop_adjust_a else R.string.ab_loop_adjust_b,
                    ),
                    onMinus1s = {
                        val next = (focusedMs - 1_000L).coerceAtLeast(0L)
                        val accepted = if (focusedPoint == RangeEndpoint.START) {
                            callbacks.onSetAbLoopA(next)
                        } else {
                            callbacks.onSetAbLoopB(next)
                        }
                        if (accepted) callbacks.onSeekToMs(next)
                    },
                    onPlus1s = {
                        val maxMs = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val next = (focusedMs + 1_000L).coerceAtMost(maxMs)
                        val accepted = if (focusedPoint == RangeEndpoint.START) {
                            callbacks.onSetAbLoopA(next)
                        } else {
                            callbacks.onSetAbLoopB(next)
                        }
                        if (accepted) callbacks.onSeekToMs(next)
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
