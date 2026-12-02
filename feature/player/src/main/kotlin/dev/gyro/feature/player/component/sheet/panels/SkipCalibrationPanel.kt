package dev.gyro.feature.player.component.sheet.panels

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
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
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import kotlin.math.abs
import kotlin.math.roundToLong

private const val DRAG_PREVIEW_SEEK_THROTTLE_MS = 140L

private enum class DualBarHandle { INTRO_END, OUTRO_START }

/**
 * 抽屉内「跳过片头/片尾」精简设定页：
 * - 上：自动跳过总开关；
 * - 中：单条全片进度条 + 左端片头滑块（0 → 结束）与右端片尾滑块（开始 → 结尾）；
 * - 下：清空 / 取消 / 保存按钮。
 */
@Composable
internal fun SkipCalibrationPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onDismiss: () -> Unit,
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val existing = state.skipProfile
    val initialIntroEnd = existing?.intro?.endMs?.coerceIn(0L, durationMs) ?: 0L
    val initialOutroStart = existing?.outro?.startMs?.coerceIn(0L, durationMs) ?: durationMs

    var introEndMs by rememberSaveable(durationMs, existing?.scopeKey) {
        mutableLongStateOf(initialIntroEnd)
    }
    var outroStartMs by rememberSaveable(durationMs, existing?.scopeKey) {
        mutableLongStateOf(initialOutroStart)
    }
    var activeHandle by rememberSaveable { mutableStateOf(DualBarHandle.INTRO_END) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val draftIntro = if (introEndMs >= 1_000L) SkipRange.of(0L, introEndMs) else null
    val draftOutro = if (durationMs - outroStartMs >= 1_000L) SkipRange.of(outroStartMs, durationMs) else null
    val dirty = draftIntro != existing?.intro || draftOutro != existing?.outro
    val canSave = state.skipCalibrationAvailable && durationMs > 0L && dirty &&
        (draftIntro != null || draftOutro != null || existing != null)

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
                subtitle = stringResource(R.string.skip_auto_desc),
                checked = state.autoSkipIntroOutro,
                onCheckedChange = callbacks.onSetAutoSkipIntroOutro,
            )
        }

        GyroSettingsGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (draftIntro != null) {
                            "${stringResource(R.string.skip_intro_title)} 00:00 → ${formatDuration(draftIntro.endMs, padHours = padHours)}"
                        } else {
                            "${stringResource(R.string.skip_intro_title)} ${stringResource(R.string.skip_intro_outro_off)}"
                        },
                        fontSize = 12.sp,
                        fontWeight = if (draftIntro != null) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (draftIntro != null) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    )
                    Text(
                        text = if (draftOutro != null) {
                            "${stringResource(R.string.skip_outro_title)} ${formatDuration(draftOutro.startMs, padHours = padHours)} → ${formatDuration(durationMs, padHours = padHours)}"
                        } else {
                            "${stringResource(R.string.skip_outro_title)} ${stringResource(R.string.skip_intro_outro_off)}"
                        },
                        fontSize = 12.sp,
                        fontWeight = if (draftOutro != null) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (draftOutro != null) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    )
                }

                DualEndIntroOutroBar(
                    durationMs = durationMs,
                    introEndMs = introEndMs,
                    outroStartMs = outroStartMs,
                    activeHandle = activeHandle,
                    onActiveHandleChange = { activeHandle = it },
                    onIntroEndChange = { introEndMs = it },
                    onOutroStartChange = { outroStartMs = it },
                    onPreviewSeekMs = callbacks.onSeekToMs,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatDuration(0L, padHours = padHours),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                    )
                    if (draftIntro != null || draftOutro != null) {
                        TextButton(
                            onClick = {
                                introEndMs = 0L
                                outroStartMs = durationMs
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.action_clear),
                                style = GyroTypography.Caption,
                                color = GyroColors.TextSecondary,
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(1.dp))
                    }
                    Text(
                        text = formatDuration(durationMs, padHours = padHours),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                    )
                }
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

@Composable
private fun DualEndIntroOutroBar(
    durationMs: Long,
    introEndMs: Long,
    outroStartMs: Long,
    activeHandle: DualBarHandle,
    onActiveHandleChange: (DualBarHandle) -> Unit,
    onIntroEndChange: (Long) -> Unit,
    onOutroStartChange: (Long) -> Unit,
    onPreviewSeekMs: (Long) -> Unit,
) {
    val density = LocalDensity.current
    val handleWidthPx = with(density) { 14.dp.toPx() }
    val horizontalInsetPx = handleWidthPx / 2f

    val latestDuration by rememberUpdatedState(durationMs)
    val latestIntroEnd by rememberUpdatedState(introEndMs)
    val latestOutroStart by rememberUpdatedState(outroStartMs)
    val latestOnHandleChange by rememberUpdatedState(onActiveHandleChange)
    val latestOnIntroEnd by rememberUpdatedState(onIntroEndChange)
    val latestOnOutroStart by rememberUpdatedState(onOutroStartChange)
    val latestOnPreviewSeek by rememberUpdatedState(onPreviewSeekMs)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .pointerInput(durationMs) {
                if (durationMs <= 0L) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val usableWidth = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)

                    fun msToX(ms: Long): Float {
                        val frac = (ms.toFloat() / latestDuration.toFloat()).coerceIn(0f, 1f)
                        return horizontalInsetPx + frac * usableWidth
                    }

                    fun xToMs(px: Float): Long {
                        val frac = ((px - horizontalInsetPx) / usableWidth).coerceIn(0f, 1f)
                        return (frac * latestDuration.toFloat()).roundToLong()
                    }

                    val introX = msToX(latestIntroEnd)
                    val outroX = msToX(latestOutroStart)
                    val handle = if (abs(down.position.x - introX) <= abs(down.position.x - outroX)) {
                        DualBarHandle.INTRO_END
                    } else {
                        DualBarHandle.OUTRO_START
                    }
                    latestOnHandleChange(handle)

                    var workingIntroEnd = latestIntroEnd
                    var workingOutroStart = latestOutroStart
                    var lastSeekMs = Long.MIN_VALUE
                    var lastSeekUptime = 0L

                    fun applyAt(px: Float, forceSeek: Boolean) {
                        val rawMs = xToMs(px)
                        val previewMs = when (handle) {
                            DualBarHandle.INTRO_END -> {
                                val next = SkipTimeline.clampIntroEndForSingleBar(
                                    candidateEndMs = rawMs,
                                    currentOutroStartMs = workingOutroStart,
                                    durationMs = latestDuration,
                                )
                                workingIntroEnd = next
                                latestOnIntroEnd(next)
                                next
                            }
                            DualBarHandle.OUTRO_START -> {
                                val next = SkipTimeline.clampOutroStartForSingleBar(
                                    candidateStartMs = rawMs,
                                    currentIntroEndMs = workingIntroEnd,
                                    durationMs = latestDuration,
                                )
                                workingOutroStart = next
                                latestOnOutroStart(next)
                                next
                            }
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
                if (durationMs <= 0L) return horizontalInsetPx
                val frac = (ms.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                return horizontalInsetPx + frac * usableW
            }

            // 底轨
            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(horizontalInsetPx, trackTop),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )

            // 片头高亮区间（0 .. introEnd）
            val introX = msToX(introEndMs)
            if (introX > horizontalInsetPx) {
                drawRoundRect(
                    color = primary.copy(alpha = 0.72f),
                    topLeft = Offset(horizontalInsetPx, trackTop),
                    size = Size(introX - horizontalInsetPx, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                )
            }

            // 片尾高亮区间（outroStart .. duration）
            val outroX = msToX(outroStartMs)
            val endEdgeX = horizontalInsetPx + usableW
            if (endEdgeX > outroX) {
                drawRoundRect(
                    color = primary.copy(alpha = 0.72f),
                    topLeft = Offset(outroX, trackTop),
                    size = Size(endEdgeX - outroX, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                )
            }

            // 左右两端可拖动手柄
            val handleH = 26.dp.toPx()
            val handleTop = centerY - handleH / 2f
            val handleRadius = CornerRadius(handleWidthPx / 2f, handleWidthPx / 2f)

            listOf(
                DualBarHandle.INTRO_END to introX,
                DualBarHandle.OUTRO_START to outroX,
            ).forEach { (handle, hx) ->
                val isFocused = handle == activeHandle
                val left = hx - handleWidthPx / 2f
                drawRoundRect(
                    color = if (isFocused) primaryLight else Color.White,
                    topLeft = Offset(left, handleTop),
                    size = Size(handleWidthPx, handleH),
                    cornerRadius = handleRadius,
                )
                drawRoundRect(
                    color = if (isFocused) Color.White else Color.Black.copy(alpha = 0.35f),
                    topLeft = Offset(left, handleTop),
                    size = Size(handleWidthPx, handleH),
                    cornerRadius = handleRadius,
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawLine(
                    color = Color(0xFF14171E),
                    start = Offset(hx, centerY - 5.dp.toPx()),
                    end = Offset(hx, centerY + 5.dp.toPx()),
                    strokeWidth = 1.4.dp.toPx(),
                )
            }
        }
    }
}
