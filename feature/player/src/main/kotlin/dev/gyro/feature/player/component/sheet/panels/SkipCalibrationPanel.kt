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
import dev.gyro.feature.player.component.sheet.common.RangeEndpoint
import dev.gyro.feature.player.component.sheet.common.RangeEndpointCard
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing
import dev.gyro.feature.player.component.sheet.common.VideoRangeSlider

private const val DEFAULT_SLIDER_WINDOW_MS = 300_000L
private const val WINDOW_EXPAND_PADDING_MS = 30_000L
private const val FALLBACK_SPAN_MS = 90_000L
private const val STEP_MS = 1_000L

/**
 * 「跳过片头/片尾」设定页：
 * - 进入自动暂停、退出恢复；即改即生效，顶部「清除」一键重置；
 * - 复用 [VideoRangeSlider] 与 [RangeEndpointCard]，支持冷开场（起点 > 0）与片尾预告（终点 < 总时长）；
 * - 拖动中仅平滑更新读数，松手后才触发 seek 并提交保存。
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
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        SkipSegmentSection(
            title = stringResource(R.string.skip_intro_title),
            kind = SkipSegmentKind.INTRO,
            range = intro,
            siblingRange = outro,
            durationMs = durationMs,
            currentTimePosMs = state.currentTimePosMs.coerceAtLeast(0L),
            padHours = padHours,
            defaultFocus = RangeEndpoint.END,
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
            defaultFocus = RangeEndpoint.START,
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

@Composable
private fun SkipSegmentSection(
    title: String,
    kind: SkipSegmentKind,
    range: SkipRange?,
    siblingRange: SkipRange?,
    durationMs: Long,
    currentTimePosMs: Long,
    padHours: Boolean,
    defaultFocus: RangeEndpoint,
    enabled: Boolean,
    onCommitRange: (SkipRange?) -> Unit,
    onSeekToMs: (Long) -> Unit,
) {
    var focusedHandle by rememberSaveable(kind) { mutableStateOf(defaultFocus) }
    var dragPreviewMs by remember { mutableStateOf<Long?>(null) }

    val window = remember(kind, durationMs, range) {
        computeCompactWindow(kind = kind, durationMs = durationMs, currentRange = range)
    }

    val effectiveStartMs = if (focusedHandle == RangeEndpoint.START && dragPreviewMs != null) {
        dragPreviewMs
    } else {
        range?.startMs
    }
    val effectiveEndMs = if (focusedHandle == RangeEndpoint.END && dragPreviewMs != null) {
        dragPreviewMs
    } else {
        range?.endMs
    }

    val statusText = if (effectiveStartMs != null && effectiveEndMs != null) {
        "${formatDuration(effectiveStartMs, padHours = padHours)} – ${formatDuration(effectiveEndMs, padHours = padHours)}"
    } else {
        stringResource(R.string.skip_intro_outro_off)
    }

    val sliderFallbackMs = if (kind == SkipSegmentKind.INTRO) window.startMs else window.endMs
    val focusedValueMs = (if (focusedHandle == RangeEndpoint.START) range?.startMs else range?.endMs)
        ?: sliderFallbackMs

    fun applyEndpoint(targetMs: Long, seekAfterCommit: Boolean): Boolean {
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
            adjustStart = focusedHandle == RangeEndpoint.START,
            durationMs = durationMs,
            siblingRange = siblingRange,
        )
        onCommitRange(clamped)
        if (seekAfterCommit && clamped != null) {
            val seekTarget = if (focusedHandle == RangeEndpoint.START) clamped.startMs else clamped.endMs
            onSeekToMs(seekTarget)
        }
        return clamped != null && clamped != range
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = title,
            statusText = statusText,
        )

        GyroSettingsGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RangeEndpointCard(
                    label = stringResource(PlayerR.string.skip_point_start),
                    timeText = effectiveStartMs?.let { formatDuration(it, padHours = padHours) }
                        ?: stringResource(R.string.ab_loop_unset),
                    focused = focusedHandle == RangeEndpoint.START,
                    hasValue = effectiveStartMs != null,
                    onClick = {
                        focusedHandle = RangeEndpoint.START
                        range?.startMs?.let(onSeekToMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                RangeEndpointCard(
                    label = stringResource(PlayerR.string.skip_point_end),
                    timeText = effectiveEndMs?.let { formatDuration(it, padHours = padHours) }
                        ?: stringResource(R.string.ab_loop_unset),
                    focused = focusedHandle == RangeEndpoint.END,
                    hasValue = effectiveEndMs != null,
                    onClick = {
                        focusedHandle = RangeEndpoint.END
                        range?.endMs?.let(onSeekToMs)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            VideoRangeSlider(
                windowStartMs = window.startMs,
                windowEndMs = window.endMs,
                rangeStartMs = range?.startMs,
                rangeEndMs = range?.endMs,
                focusedEndpoint = focusedHandle,
                focusedValueMs = focusedValueMs,
                padHours = padHours,
                enabled = enabled && window.endMs > window.startMs,
                onDragPreviewMs = { dragPreviewMs = it },
                onCommitMs = { releasedMs -> applyEndpoint(targetMs = releasedMs, seekAfterCommit = true) },
            )

            GyroGroupDivider(insetStart = GyroDimens.ContentInset, insetEnd = GyroDimens.ContentInset)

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
                        val base = (if (focusedHandle == RangeEndpoint.START) range?.startMs else range?.endMs)
                            ?: return@GyroChip
                        applyEndpoint(targetMs = (base - STEP_MS).coerceAtLeast(0L), seekAfterCommit = true)
                    },
                )
                GyroChip(
                    label = stringResource(PlayerR.string.skip_step_plus_1s),
                    selected = false,
                    enabled = enabled && range != null,
                    onClick = {
                        val base = (if (focusedHandle == RangeEndpoint.START) range?.startMs else range?.endMs)
                            ?: return@GyroChip
                        applyEndpoint(targetMs = (base + STEP_MS).coerceAtMost(durationMs), seekAfterCommit = true)
                    },
                )
            }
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
    handle: RangeEndpoint,
    targetMs: Long,
    existing: SkipRange?,
    durationMs: Long,
): Pair<Long, Long> {
    if (existing != null) {
        return when (handle) {
            RangeEndpoint.START -> targetMs to existing.endMs
            RangeEndpoint.END -> existing.startMs to targetMs
        }
    }
    return when (kind) {
        SkipSegmentKind.INTRO -> when (handle) {
            RangeEndpoint.START -> targetMs to minOf(durationMs, targetMs + FALLBACK_SPAN_MS)
            RangeEndpoint.END -> 0L to targetMs
        }
        SkipSegmentKind.OUTRO -> when (handle) {
            RangeEndpoint.START -> targetMs to durationMs
            RangeEndpoint.END -> maxOf(0L, targetMs - FALLBACK_SPAN_MS) to targetMs
        }
    }
}
