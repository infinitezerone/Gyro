package dev.gyro.feature.player.component.sheet.panels

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.SkipBarWindow
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import kotlin.math.abs
import kotlin.math.roundToLong

private const val DRAG_PREVIEW_SEEK_THROTTLE_MS = 140L

private enum class RangeBarHandle { START, END }

/**
 * 抽屉内「跳过片头/片尾」设定页：
 * - 上：自动跳过开关；
 * - 中：片头与片尾各自一条局部放大双端范围条（支持冷开场起点与片尾后预告终点自由调节，手柄合拢即关闭）；
 * - 下：取消 / 保存按钮。
 */
@Composable
internal fun SkipCalibrationPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onDismiss: () -> Unit,
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val existing = state.skipProfile
    val initialIntroStart = existing?.intro?.startMs?.coerceIn(0L, durationMs) ?: -1L
    val initialIntroEnd = existing?.intro?.endMs?.coerceIn(0L, durationMs) ?: -1L
    val initialOutroStart = existing?.outro?.startMs?.coerceIn(0L, durationMs) ?: -1L
    val initialOutroEnd = existing?.outro?.endMs?.coerceIn(0L, durationMs) ?: -1L

    var introStartMs by rememberSaveable(durationMs, existing?.scopeKey) {
        mutableLongStateOf(initialIntroStart)
    }
    var introEndMs by rememberSaveable(durationMs, existing?.scopeKey) {
        mutableLongStateOf(initialIntroEnd)
    }
    var outroStartMs by rememberSaveable(durationMs, existing?.scopeKey) {
        mutableLongStateOf(initialOutroStart)
    }
    var outroEndMs by rememberSaveable(durationMs, existing?.scopeKey) {
        mutableLongStateOf(initialOutroEnd)
    }

    var focusedKind by rememberSaveable { mutableStateOf(SkipSegmentKind.INTRO) }
    var focusedHandle by rememberSaveable { mutableStateOf(RangeBarHandle.END) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val draftIntro = toRangeOrNull(introStartMs, introEndMs)
    val draftOutro = toRangeOrNull(outroStartMs, outroEndMs)
    val dirty = draftIntro != existing?.intro || draftOutro != existing?.outro
    val canSave = state.skipCalibrationAvailable && durationMs > 0L && dirty &&
        (draftIntro != null || draftOutro != null || existing != null)

    val introWindow = remember(durationMs, existing?.intro) {
        SkipTimeline.segmentWindow(SkipSegmentKind.INTRO, durationMs, existing?.intro)
    }
    val outroWindow = remember(durationMs, existing?.outro) {
        SkipTimeline.segmentWindow(SkipSegmentKind.OUTRO, durationMs, existing?.outro)
    }
    val padHours = durationMs >= 3_600_000L

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.skip_auto_title),
                checked = state.autoSkipIntroOutro,
                onCheckedChange = callbacks.onSetAutoSkipIntroOutro,
            )
        }

        GyroSettingsGroup {
            Column(modifier = Modifier.fillMaxWidth()) {
                SegmentRangeSection(
                    title = stringResource(R.string.skip_intro_title),
                    kind = SkipSegmentKind.INTRO,
                    range = draftIntro,
                    siblingRange = draftOutro,
                    window = introWindow,
                    durationMs = durationMs,
                    padHours = padHours,
                    focusedHandle = if (focusedKind == SkipSegmentKind.INTRO) focusedHandle else null,
                    onFocusHandle = { handle ->
                        focusedKind = SkipSegmentKind.INTRO
                        focusedHandle = handle
                    },
                    onRangeChange = { next ->
                        introStartMs = next?.startMs ?: -1L
                        introEndMs = next?.endMs ?: -1L
                    },
                    onPreviewSeekMs = callbacks.onSeekToMs,
                )

                GyroGroupDivider(insetStart = GyroDimens.ContentInset)

                SegmentRangeSection(
                    title = stringResource(R.string.skip_outro_title),
                    kind = SkipSegmentKind.OUTRO,
                    range = draftOutro,
                    siblingRange = draftIntro,
                    window = outroWindow,
                    durationMs = durationMs,
                    padHours = padHours,
                    focusedHandle = if (focusedKind == SkipSegmentKind.OUTRO) focusedHandle else null,
                    onFocusHandle = { handle ->
                        focusedKind = SkipSegmentKind.OUTRO
                        focusedHandle = handle
                    },
                    onRangeChange = { next ->
                        outroStartMs = next?.startMs ?: -1L
                        outroEndMs = next?.endMs ?: -1L
                    },
                    onPreviewSeekMs = callbacks.onSeekToMs,
                )
            }
        }

        if (!state.skipCalibrationAvailable) {
            Text(
                text = stringResource(R.string.skip_scope_unavailable),
                style = GyroTypography.Caption,
                color = GyroColors.AccentOrange,
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dirty) {
                Text(
                    text = stringResource(R.string.skip_unsaved),
                    style = GyroTypography.Caption,
                    color = GyroColors.AccentOrange,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            TextButton(onClick = { if (dirty) confirmDiscard = true else onDismiss() }) {
                Text(text = stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
            Button(
                onClick = {
                    if (draftIntro == null && draftOutro == null) {
                        callbacks.onClearSkipCalibration()
                    } else {
                        callbacks.onSaveSkipCalibration(draftIntro, draftOutro)
                    }
                    onDismiss()
                },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = Color.White,
                    disabledContainerColor = Color.White.copy(alpha = 0.10f),
                    disabledContentColor = Color.White.copy(alpha = 0.38f),
                ),
            ) {
                Text(text = stringResource(R.string.action_save), fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.skip_confirm_discard_title)) },
            text = { Text(stringResource(R.string.skip_confirm_discard_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        onDismiss()
                    },
                ) {
                    Text(text = stringResource(R.string.action_discard), color = GyroColors.AccentOrange)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(text = stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
                }
            },
            containerColor = GyroColors.PanelCardElevated,
        )
    }
}

private fun toRangeOrNull(startMs: Long, endMs: Long): SkipRange? =
    if (startMs >= 0L && endMs - startMs >= SkipTimeline.MIN_BAR_RANGE_MS) {
        SkipRange.of(startMs, endMs)
    } else {
        null
    }

@Composable
private fun SegmentRangeSection(
    title: String,
    kind: SkipSegmentKind,
    range: SkipRange?,
    siblingRange: SkipRange?,
    window: SkipBarWindow,
    durationMs: Long,
    padHours: Boolean,
    focusedHandle: RangeBarHandle?,
    onFocusHandle: (RangeBarHandle) -> Unit,
    onRangeChange: (SkipRange?) -> Unit,
    onPreviewSeekMs: (Long) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextPrimary,
            )
            Text(
                text = if (range != null) {
                    "${formatDuration(range.startMs, padHours = padHours)} → ${formatDuration(range.endMs, padHours = padHours)}"
                } else {
                    stringResource(R.string.skip_intro_outro_off)
                },
                fontSize = 13.sp,
                fontWeight = if (range != null) FontWeight.SemiBold else FontWeight.Normal,
                color = if (range != null) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            )
        }

        SegmentRangeBar(
            kind = kind,
            range = range,
            siblingRange = siblingRange,
            window = window,
            durationMs = durationMs,
            focusedHandle = focusedHandle,
            onFocusHandle = onFocusHandle,
            onRangeChange = onRangeChange,
            onPreviewSeekMs = onPreviewSeekMs,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDuration(window.startMs, padHours = padHours),
                style = GyroTypography.Caption,
                color = GyroColors.TextMuted,
            )
            Text(
                text = formatDuration(window.endMs, padHours = padHours),
                style = GyroTypography.Caption,
                color = GyroColors.TextMuted,
            )
        }
    }
}

@Composable
private fun SegmentRangeBar(
    kind: SkipSegmentKind,
    range: SkipRange?,
    siblingRange: SkipRange?,
    window: SkipBarWindow,
    durationMs: Long,
    focusedHandle: RangeBarHandle?,
    onFocusHandle: (RangeBarHandle) -> Unit,
    onRangeChange: (SkipRange?) -> Unit,
    onPreviewSeekMs: (Long) -> Unit,
) {
    val density = LocalDensity.current
    val handleWidthPx = with(density) { 14.dp.toPx() }
    val horizontalInsetPx = handleWidthPx / 2f

    val latestRange by rememberUpdatedState(range)
    val latestSibling by rememberUpdatedState(siblingRange)
    val latestWindow by rememberUpdatedState(window)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestOnFocus by rememberUpdatedState(onFocusHandle)
    val latestOnRangeChange by rememberUpdatedState(onRangeChange)
    val latestOnPreviewSeek by rememberUpdatedState(onPreviewSeekMs)

    val restMs = when (kind) {
        SkipSegmentKind.INTRO -> window.startMs
        SkipSegmentKind.OUTRO -> window.endMs
    }
    val displayStartMs = range?.startMs ?: restMs
    val displayEndMs = range?.endMs ?: restMs

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(kind, window, durationMs) {
                if (durationMs <= 0L || window.spanMs <= 0L) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val usableWidth = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)

                    fun msToX(ms: Long): Float {
                        val frac = ((ms - latestWindow.startMs).toFloat() / latestWindow.spanMs.toFloat())
                            .coerceIn(0f, 1f)
                        return horizontalInsetPx + frac * usableWidth
                    }

                    fun xToMs(px: Float): Long {
                        val frac = ((px - horizontalInsetPx) / usableWidth).coerceIn(0f, 1f)
                        return latestWindow.startMs + (frac * latestWindow.spanMs.toFloat()).roundToLong()
                    }

                    val initial = latestRange
                    val activeHandle: RangeBarHandle
                    val anchorMs: Long
                    if (initial == null) {
                        when (kind) {
                            SkipSegmentKind.INTRO -> {
                                activeHandle = RangeBarHandle.END
                                anchorMs = latestWindow.startMs
                            }
                            SkipSegmentKind.OUTRO -> {
                                activeHandle = RangeBarHandle.START
                                anchorMs = latestWindow.endMs
                            }
                        }
                    } else {
                        val startX = msToX(initial.startMs)
                        val endX = msToX(initial.endMs)
                        if (abs(down.position.x - startX) <= abs(down.position.x - endX)) {
                            activeHandle = RangeBarHandle.START
                            anchorMs = initial.endMs
                        } else {
                            activeHandle = RangeBarHandle.END
                            anchorMs = initial.startMs
                        }
                    }
                    latestOnFocus(activeHandle)

                    var lastSeekMs = Long.MIN_VALUE
                    var lastSeekUptime = 0L

                    fun applyAt(px: Float, forceSeek: Boolean) {
                        val rawMs = xToMs(px)
                        val candidateStart = if (activeHandle == RangeBarHandle.START) rawMs else anchorMs
                        val candidateEnd = if (activeHandle == RangeBarHandle.END) rawMs else anchorMs
                        val next = SkipTimeline.clampRangeForBar(
                            kind = kind,
                            candidateStartMs = candidateStart,
                            candidateEndMs = candidateEnd,
                            adjustStart = activeHandle == RangeBarHandle.START,
                            durationMs = latestDuration,
                            siblingRange = latestSibling,
                        )
                        latestOnRangeChange(next)
                        val previewMs = when {
                            next == null -> rawMs.coerceIn(0L, latestDuration)
                            activeHandle == RangeBarHandle.START -> next.startMs
                            else -> next.endMs
                        }
                        val now = SystemClock.uptimeMillis()
                        if (forceSeek || (previewMs != lastSeekMs && now - lastSeekUptime >= DRAG_PREVIEW_SEEK_THROTTLE_MS)) {
                            lastSeekMs = previewMs
                            lastSeekUptime = now
                            latestOnPreviewSeek(previewMs)
                        }
                    }

                    applyAt(down.position.x, forceSeek = false)
                    var lastX = down.position.x
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            change.consume()
                            lastX = change.position.x
                            applyAt(lastX, forceSeek = false)
                        } else {
                            change.consume()
                            applyAt(lastX, forceSeek = true)
                            break
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val primary = GyroColors.Primary
        val primaryLight = GyroColors.PrimaryLight
        Canvas(modifier = Modifier.fillMaxSize()) {
            val usableW = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val trackH = 6.dp.toPx()
            val trackTop = centerY - trackH / 2f

            fun msToX(ms: Long): Float {
                val frac = ((ms - window.startMs).toFloat() / window.spanMs.toFloat()).coerceIn(0f, 1f)
                return horizontalInsetPx + frac * usableW
            }

            // 底轨
            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(horizontalInsetPx, trackTop),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )

            val startX = msToX(displayStartMs)
            val endX = msToX(displayEndMs)
            if (range != null && endX > startX) {
                drawRoundRect(
                    color = primary.copy(alpha = 0.78f),
                    topLeft = Offset(startX, trackTop),
                    size = Size(endX - startX, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                )
            }

            val handleH = 24.dp.toPx()
            val handleTop = centerY - handleH / 2f
            val handleRadius = CornerRadius(handleWidthPx / 2f, handleWidthPx / 2f)

            val handles = listOf(
                RangeBarHandle.START to startX,
                RangeBarHandle.END to endX,
            )
            handles.forEach { (handle, hx) ->
                val isFocused = handle == focusedHandle
                val fillColor = when {
                    range == null -> Color.White.copy(alpha = 0.55f)
                    isFocused -> primaryLight
                    else -> Color.White
                }
                val strokeColor = when {
                    range == null -> Color.Black.copy(alpha = 0.35f)
                    isFocused -> Color.White
                    else -> Color.Black.copy(alpha = 0.35f)
                }
                val left = hx - handleWidthPx / 2f
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(left, handleTop),
                    size = Size(handleWidthPx, handleH),
                    cornerRadius = handleRadius,
                )
                drawRoundRect(
                    color = strokeColor,
                    topLeft = Offset(left, handleTop),
                    size = Size(handleWidthPx, handleH),
                    cornerRadius = handleRadius,
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawLine(
                    color = Color(0xFF14171E),
                    start = Offset(hx, centerY - 4.5.dp.toPx()),
                    end = Offset(hx, centerY + 4.5.dp.toPx()),
                    strokeWidth = 1.4.dp.toPx(),
                )
            }
        }
    }
}
