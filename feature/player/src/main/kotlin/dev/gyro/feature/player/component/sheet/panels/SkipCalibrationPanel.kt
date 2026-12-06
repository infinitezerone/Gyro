package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.SkipBarWindow
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState

private const val DEFAULT_SLIDER_WINDOW_MS = 300_000L
private const val WINDOW_EXPAND_PADDING_MS = 30_000L
private const val FALLBACK_SPAN_MS = 90_000L
private const val STEP_MS = 1_000L

private enum class RangeBarHandle { START, END }

/**
 * 「跳过片头/片尾」设定页：
 * - 进入自动暂停、退出恢复；即改即生效，顶部「清除」一键重置；
 * - 支持冷开场（片头起点 > 0）与片尾后预告（片尾终点 < 总时长）：通过上方焦点卡切换精调起点或终点；
 * - 单手柄滑条拖动时仅实时刷新时间读数，松手才触发 seek 对齐画面。
 */
@Composable
internal fun SkipCalibrationPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    @Suppress("UNUSED_PARAMETER") onDismiss: () -> Unit = {},
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val intro = state.skipProfile?.intro
    val outro = state.skipProfile?.outro
    val padHours = durationMs >= 3_600_000L

    fun commitRanges(nextIntro: SkipRange?, nextOutro: SkipRange?) {
        if (nextIntro == null && nextOutro == null) {
            callbacks.onClearSkipCalibration()
        } else {
            callbacks.onSaveSkipCalibration(nextIntro, nextOutro)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SkipSegmentSection(
            title = stringResource(R.string.skip_intro_title),
            kind = SkipSegmentKind.INTRO,
            range = intro,
            siblingRange = outro,
            durationMs = durationMs,
            currentTimePosMs = state.currentTimePosMs.coerceAtLeast(0L),
            padHours = padHours,
            defaultFocus = RangeBarHandle.END,
            enabled = state.skipCalibrationAvailable && durationMs > 0L,
            onCommitRange = { nextIntro -> commitRanges(nextIntro, outro) },
            onSeekToMs = callbacks.onSeekToMs,
        )

        SkipSegmentSection(
            title = stringResource(R.string.skip_outro_title),
            kind = SkipSegmentKind.OUTRO,
            range = outro,
            siblingRange = intro,
            durationMs = durationMs,
            currentTimePosMs = state.currentTimePosMs.coerceAtLeast(0L),
            padHours = padHours,
            defaultFocus = RangeBarHandle.START,
            enabled = state.skipCalibrationAvailable && durationMs > 0L,
            onCommitRange = { nextOutro -> commitRanges(intro, nextOutro) },
            onSeekToMs = callbacks.onSeekToMs,
        )

        if (!state.skipCalibrationAvailable) {
            Text(
                text = stringResource(R.string.skip_scope_unavailable),
                style = GyroTypography.Caption,
                color = GyroColors.AccentOrange,
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SkipSegmentSection(
    title: String,
    kind: SkipSegmentKind,
    range: SkipRange?,
    siblingRange: SkipRange?,
    durationMs: Long,
    currentTimePosMs: Long,
    padHours: Boolean,
    defaultFocus: RangeBarHandle,
    enabled: Boolean,
    onCommitRange: (SkipRange?) -> Unit,
    onSeekToMs: (Long) -> Unit,
) {
    var focusedHandle by rememberSaveable(kind) { mutableStateOf(defaultFocus) }
    var dragPreviewMs by remember(kind, range) { mutableStateOf<Long?>(null) }

    val statusText = if (range != null) {
        "${formatDuration(range.startMs, padHours = padHours)} – ${formatDuration(range.endMs, padHours = padHours)}"
    } else {
        stringResource(R.string.skip_intro_outro_off)
    }

    val window = remember(kind, durationMs, range) {
        computeCompactWindow(kind = kind, durationMs = durationMs, currentRange = range)
    }

    val effectiveStartMs = if (focusedHandle == RangeBarHandle.START && dragPreviewMs != null) {
        dragPreviewMs!!
    } else {
        range?.startMs
    }
    val effectiveEndMs = if (focusedHandle == RangeBarHandle.END && dragPreviewMs != null) {
        dragPreviewMs!!
    } else {
        range?.endMs
    }

    val sliderFallbackMs = when (focusedHandle) {
        RangeBarHandle.START -> if (kind == SkipSegmentKind.INTRO) window.startMs else window.endMs
        RangeBarHandle.END -> if (kind == SkipSegmentKind.INTRO) window.startMs else window.endMs
    }
    val focusedValueMs = (if (focusedHandle == RangeBarHandle.START) effectiveStartMs else effectiveEndMs)
        ?: sliderFallbackMs

    fun applyEndpoint(targetMs: Long, seekAfterCommit: Boolean) {
        val (candStart, candEnd) = resolveCandidateBounds(
            kind = kind,
            handle = focusedHandle,
            targetMs = targetMs,
            existing = range,
            durationMs = durationMs,
        )
        val clamped = SkipTimeline.clampRangeForBar(
            kind = kind,
            candidateStartMs = candStart,
            candidateEndMs = candEnd,
            adjustStart = focusedHandle == RangeBarHandle.START,
            durationMs = durationMs,
            siblingRange = siblingRange,
        )
        onCommitRange(clamped)
        if (seekAfterCommit && clamped != null) {
            val seekTarget = if (focusedHandle == RangeBarHandle.START) clamped.startMs else clamped.endMs
            onSeekToMs(seekTarget)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        dev.gyro.feature.player.component.sheet.common.SheetSectionHeader(
            title = title,
            statusText = statusText,
        )

        GyroSettingsGroup {
            // 1. 起点 / 终点焦点卡
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EndpointFocusCard(
                    label = stringResource(PlayerR.string.skip_point_start),
                    timeText = effectiveStartMs?.let { formatDuration(it, padHours = padHours) }
                        ?: stringResource(R.string.ab_loop_unset),
                    focused = focusedHandle == RangeBarHandle.START,
                    hasValue = effectiveStartMs != null,
                    onClick = {
                        focusedHandle = RangeBarHandle.START
                        effectiveStartMs?.let(onSeekToMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                EndpointFocusCard(
                    label = stringResource(PlayerR.string.skip_point_end),
                    timeText = effectiveEndMs?.let { formatDuration(it, padHours = padHours) }
                        ?: stringResource(R.string.ab_loop_unset),
                    focused = focusedHandle == RangeBarHandle.END,
                    hasValue = effectiveEndMs != null,
                    onClick = {
                        focusedHandle = RangeBarHandle.END
                        effectiveEndMs?.let(onSeekToMs)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // 2. 单手柄大热区滑条：拖动仅更新读数，松手才 seek 画面并提交
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset),
            ) {
                Slider(
                    value = focusedValueMs.coerceIn(window.startMs, window.endMs).toFloat(),
                    onValueChange = { raw ->
                        dragPreviewMs = raw.toLong().coerceIn(window.startMs, window.endMs)
                    },
                    onValueChangeFinished = {
                        val releasedMs = dragPreviewMs ?: focusedValueMs
                        dragPreviewMs = null
                        applyEndpoint(targetMs = releasedMs, seekAfterCommit = true)
                    },
                    valueRange = window.startMs.toFloat()..window.endMs.coerceAtLeast(window.startMs + 1L).toFloat(),
                    enabled = enabled && window.endMs > window.startMs,
                    colors = SliderDefaults.colors(
                        thumbColor = GyroColors.PrimaryLight,
                        activeTrackColor = GyroColors.Primary,
                        inactiveTrackColor = GyroColors.PanelTrack,
                    ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatDuration(window.startMs, padHours = padHours),
                        fontSize = 11.sp,
                        color = GyroColors.TextMuted,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text(
                        text = formatDuration(window.endMs, padHours = padHours),
                        fontSize = 11.sp,
                        color = GyroColors.TextMuted,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            GyroGroupDivider(insetStart = GyroDimens.ContentInset, insetEnd = GyroDimens.ContentInset)

            // 3. 一键设为当前 + ±1s 逐帧步进
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroChip(
                    label = stringResource(PlayerR.string.skip_set_current),
                    selected = true,
                    enabled = enabled,
                    onClick = { applyEndpoint(targetMs = currentTimePosMs, seekAfterCommit = false) },
                    modifier = Modifier.weight(1f),
                )
                GyroChip(
                    label = stringResource(PlayerR.string.skip_step_minus_1s),
                    selected = false,
                    enabled = enabled && range != null,
                    onClick = {
                        val base = (if (focusedHandle == RangeBarHandle.START) range?.startMs else range?.endMs)
                            ?: return@GyroChip
                        applyEndpoint(targetMs = (base - STEP_MS).coerceAtLeast(0L), seekAfterCommit = true)
                    },
                )
                GyroChip(
                    label = stringResource(PlayerR.string.skip_step_plus_1s),
                    selected = false,
                    enabled = enabled && range != null,
                    onClick = {
                        val base = (if (focusedHandle == RangeBarHandle.START) range?.startMs else range?.endMs)
                            ?: return@GyroChip
                        applyEndpoint(targetMs = (base + STEP_MS).coerceAtMost(durationMs), seekAfterCommit = true)
                    },
                )
            }
        }
    }
}

@Composable
private fun EndpointFocusCard(
    label: String,
    timeText: String,
    focused: Boolean,
    hasValue: Boolean,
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
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = if (focused) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            )
            Text(
                text = timeText,
                fontSize = 14.sp,
                fontWeight = if (hasValue || focused) FontWeight.SemiBold else FontWeight.Normal,
                color = if (hasValue) GyroColors.TextPrimary else GyroColors.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

private fun computeCompactWindow(
    kind: SkipSegmentKind,
    durationMs: Long,
    currentRange: SkipRange?,
): SkipBarWindow {
    if (durationMs <= 0L) return SkipBarWindow(0L, 0L)
    if (durationMs <= DEFAULT_SLIDER_WINDOW_MS) return SkipBarWindow(0L, durationMs)
    return when (kind) {
        SkipSegmentKind.INTRO -> {
            val expanded = currentRange?.endMs?.let { it + WINDOW_EXPAND_PADDING_MS } ?: 0L
            SkipBarWindow(0L, maxOf(DEFAULT_SLIDER_WINDOW_MS, expanded).coerceIn(0L, durationMs))
        }
        SkipSegmentKind.OUTRO -> {
            val baseStart = (durationMs - DEFAULT_SLIDER_WINDOW_MS).coerceAtLeast(0L)
            val expanded = currentRange?.startMs?.let { (it - WINDOW_EXPAND_PADDING_MS).coerceAtLeast(0L) }
                ?: durationMs
            SkipBarWindow(minOf(baseStart, expanded).coerceIn(0L, durationMs), durationMs)
        }
    }
}

private fun resolveCandidateBounds(
    kind: SkipSegmentKind,
    handle: RangeBarHandle,
    targetMs: Long,
    existing: SkipRange?,
    durationMs: Long,
): Pair<Long, Long> {
    if (existing != null) {
        return when (handle) {
            RangeBarHandle.START -> targetMs to existing.endMs
            RangeBarHandle.END -> existing.startMs to targetMs
        }
    }
    return when (kind) {
        SkipSegmentKind.INTRO -> when (handle) {
            RangeBarHandle.START -> targetMs to minOf(durationMs, targetMs + FALLBACK_SPAN_MS)
            RangeBarHandle.END -> 0L to targetMs
        }
        SkipSegmentKind.OUTRO -> when (handle) {
            RangeBarHandle.START -> targetMs to durationMs
            RangeBarHandle.END -> maxOf(0L, targetMs - FALLBACK_SPAN_MS) to targetMs
        }
    }
}
