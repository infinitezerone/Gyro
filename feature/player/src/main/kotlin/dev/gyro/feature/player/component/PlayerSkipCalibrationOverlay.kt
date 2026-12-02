package dev.gyro.feature.player.component

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.SkipCalibrationWindow
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.time.formatDuration
import kotlin.math.abs
import kotlin.math.roundToLong

private const val UNSET_MS = -1L
private const val STANDARD_ANIME_INTRO_MS = 90_000L
private const val DRAG_SEEK_THROTTLE_MS = 140L

private enum class CalibrationHandle { START, END }

/**
 * 画上实时双端标定条（底部悬浮半透明卡片）：
 * - 按时长自动聚焦窗口（<= 8 分钟展示全片，长视频分别聚焦片头前 6 分钟 / 片尾后 6 分钟）；
 * - 拖动左右手柄即实时 seek 预览切点帧，并内置针对当前激活端点的 ±1s/±5s 微调与一键预设；
 * - 本地与网络流统一适用，点「保存」后写入目录级配置。
 */
@Composable
internal fun PlayerSkipCalibrationOverlay(
    existingProfile: SkipProfile?,
    autoSkipEnabled: Boolean,
    skipCalibrationAvailable: Boolean,
    isPlaying: Boolean,
    timePosMsProvider: () -> Long,
    durationMs: Long,
    chapters: List<ChapterInfo>,
    isLandscape: Boolean,
    landscapeHorizontalInset: Dp,
    onTogglePlayPause: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onToggleAutoSkip: (Boolean) -> Unit,
    onSave: (SkipRange?, SkipRange?) -> Unit,
    onClearSaved: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by rememberSaveable { mutableStateOf(SkipSegmentKind.INTRO) }
    var focusedHandle by rememberSaveable { mutableStateOf(CalibrationHandle.END) }
    var introStart by rememberSaveable { mutableLongStateOf(existingProfile?.intro?.startMs ?: UNSET_MS) }
    var introEnd by rememberSaveable { mutableLongStateOf(existingProfile?.intro?.endMs ?: UNSET_MS) }
    var outroStart by rememberSaveable { mutableLongStateOf(existingProfile?.outro?.startMs ?: UNSET_MS) }
    var outroEnd by rememberSaveable { mutableLongStateOf(existingProfile?.outro?.endMs ?: UNSET_MS) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }

    val draftIntro = calibrationRangeOf(introStart, introEnd)
    val draftOutro = calibrationRangeOf(outroStart, outroEnd)
    val dirty = draftIntro != existingProfile?.intro || draftOutro != existingProfile?.outro
    val canSave = skipCalibrationAvailable && dirty &&
        (draftIntro != null || draftOutro != null || existingProfile != null)

    val activeRange = if (activeTab == SkipSegmentKind.INTRO) draftIntro else draftOutro
    val siblingRange = if (activeTab == SkipSegmentKind.INTRO) draftOutro else draftIntro

    // 拖拽期间锁定窗口起止，避免手指移动时比例尺突跳。
    var window by remember(activeTab, durationMs) {
        mutableStateOf(SkipTimeline.calibrationWindow(activeTab, durationMs, activeRange))
    }
    if (!isDraggingSlider) {
        val desired = SkipTimeline.calibrationWindow(activeTab, durationMs, activeRange)
        if (desired != window) window = desired
    }

    val currentPos = timePosMsProvider().coerceIn(0L, durationMs.coerceAtLeast(0L))
    val applyRange: (SkipRange?) -> Unit = { updated ->
        if (activeTab == SkipSegmentKind.INTRO) {
            introStart = updated?.startMs ?: UNSET_MS
            introEnd = updated?.endMs ?: UNSET_MS
        } else {
            outroStart = updated?.startMs ?: UNSET_MS
            outroEnd = updated?.endMs ?: UNSET_MS
        }
    }

    BackHandler {
        if (dirty) confirmDiscard = true else onClose()
    }

    val horizontalPadding = if (isLandscape) landscapeHorizontalInset + 12.dp else 12.dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = horizontalPadding, vertical = 12.dp)
            .widthIn(max = 680.dp),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xEB14171E),
        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CalibrationHeaderRow(
                activeTab = activeTab,
                autoSkipEnabled = autoSkipEnabled,
                canSave = canSave,
                onSelectTab = { nextTab ->
                    activeTab = nextTab
                    focusedHandle = if (nextTab == SkipSegmentKind.INTRO) CalibrationHandle.END else CalibrationHandle.START
                },
                onToggleAutoSkip = { onToggleAutoSkip(!autoSkipEnabled) },
                onCancel = { if (dirty) confirmDiscard = true else onClose() },
                onSave = {
                    if (draftIntro == null && draftOutro == null) {
                        onClearSaved()
                    } else {
                        onSave(draftIntro, draftOutro)
                    }
                    onClose()
                },
            )

            // 双端范围滑块（自带窗口边界刻度与播放头位置指示）
            SkipRangeSlider(
                window = window,
                durationMs = durationMs,
                activeTab = activeTab,
                activeRange = activeRange,
                siblingRange = siblingRange,
                playheadMs = currentPos,
                chapters = chapters,
                focusedHandle = focusedHandle,
                onFocusedHandleChange = { focusedHandle = it },
                onRangeChange = applyRange,
                onPreviewSeekMs = onSeekToMs,
                onDragStateChange = { isDraggingSlider = it },
            )

            // 窗口起止时间 + 当前选中区间摘要
            val padHours = durationMs >= 3_600_000L
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatDuration(window.startMs, padHours = padHours),
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.55f),
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (activeRange != null) {
                        val lenSec = (activeRange.lengthMs / 1_000L).toInt()
                        "${formatDuration(activeRange.startMs, padHours = padHours)} → ${
                            formatDuration(activeRange.endMs, padHours = padHours)
                        } (${stringResource(R.string.skip_seconds_fmt, lenSec)})"
                    } else {
                        stringResource(R.string.skip_slider_unset_hint)
                    },
                    fontSize = 12.sp,
                    fontWeight = if (activeRange != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (activeRange != null) GyroColors.PrimaryLight else Color.White.copy(alpha = 0.65f),
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = formatDuration(window.endMs, padHours = padHours),
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.55f),
                )
            }

            // 播放控制 + 目标端点微调
            CalibrationTransportAndNudgeRow(
                isPlaying = isPlaying,
                currentPosMs = currentPos,
                durationMs = durationMs,
                activeTab = activeTab,
                activeRange = activeRange,
                siblingRange = siblingRange,
                focusedHandle = focusedHandle,
                onSelectHandle = { handle ->
                    focusedHandle = handle
                    activeRange?.let { range ->
                        onSeekToMs(if (handle == CalibrationHandle.START) range.startMs else range.endMs)
                    }
                },
                onTogglePlayPause = onTogglePlayPause,
                onNudge = { deltaMs ->
                    val range = activeRange
                    if (range == null) {
                        val target = (currentPos + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(0L))
                        onSeekToMs(target)
                    } else {
                        val adjustStart = focusedHandle == CalibrationHandle.START
                        val clamped = SkipTimeline.clampRangeForCalibration(
                            kind = activeTab,
                            candidateStartMs = if (adjustStart) range.startMs + deltaMs else range.startMs,
                            candidateEndMs = if (adjustStart) range.endMs else range.endMs + deltaMs,
                            adjustStart = adjustStart,
                            durationMs = durationMs,
                            siblingRange = siblingRange,
                        )
                        applyRange(clamped)
                        onSeekToMs(if (adjustStart) clamped.startMs else clamped.endMs)
                    }
                },
                onClear = { applyRange(null) },
            )

            // 快捷定标与语义一键预设
            CalibrationPresetsRow(
                activeTab = activeTab,
                currentPosMs = currentPos,
                durationMs = durationMs,
                activeRange = activeRange,
                siblingRange = siblingRange,
                onApplyRange = { updated ->
                    applyRange(updated)
                },
                onSelectHandle = { focusedHandle = it },
            )

            if (!skipCalibrationAvailable) {
                Text(
                    text = stringResource(R.string.skip_scope_unavailable),
                    fontSize = 11.sp,
                    color = GyroColors.AccentOrange,
                )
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
                        onClose()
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
private fun SkipRangeSlider(
    window: SkipCalibrationWindow,
    durationMs: Long,
    activeTab: SkipSegmentKind,
    activeRange: SkipRange?,
    siblingRange: SkipRange?,
    playheadMs: Long,
    chapters: List<ChapterInfo>,
    focusedHandle: CalibrationHandle,
    onFocusedHandleChange: (CalibrationHandle) -> Unit,
    onRangeChange: (SkipRange) -> Unit,
    onPreviewSeekMs: (Long) -> Unit,
    onDragStateChange: (Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val handleWidthPx = with(density) { 14.dp.toPx() }
    val horizontalInsetPx = handleWidthPx / 2f

    val latestWindow by rememberUpdatedState(window)
    val latestRange by rememberUpdatedState(activeRange)
    val latestSibling by rememberUpdatedState(siblingRange)
    val latestTab by rememberUpdatedState(activeTab)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestOnRangeChange by rememberUpdatedState(onRangeChange)
    val latestOnFocusedChange by rememberUpdatedState(onFocusedHandleChange)
    val latestOnPreviewSeek by rememberUpdatedState(onPreviewSeekMs)
    val latestOnDragStateChange by rememberUpdatedState(onDragStateChange)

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

                    fun xToMs(px: Float): Long {
                        val frac = ((px - horizontalInsetPx) / usableWidth).coerceIn(0f, 1f)
                        return (latestWindow.startMs + (frac * latestWindow.spanMs)).roundToLong()
                    }

                    fun msToX(ms: Long): Float {
                        val frac = ((ms - latestWindow.startMs).toFloat() / latestWindow.spanMs).coerceIn(0f, 1f)
                        return horizontalInsetPx + frac * usableWidth
                    }

                    var workingRange = latestRange
                    val handle: CalibrationHandle = if (workingRange == null) {
                        val tapMs = xToMs(down.position.x)
                        val created = SkipTimeline.defaultRangeFromTap(
                            kind = latestTab,
                            tapMs = tapMs,
                            durationMs = latestDuration,
                            siblingRange = latestSibling,
                        )
                        workingRange = created
                        latestOnRangeChange(created)
                        if (latestTab == SkipSegmentKind.INTRO) CalibrationHandle.END else CalibrationHandle.START
                    } else {
                        val startX = msToX(workingRange.startMs)
                        val endX = msToX(workingRange.endMs)
                        val distStart = abs(down.position.x - startX)
                        val distEnd = abs(down.position.x - endX)
                        if (distStart < distEnd) CalibrationHandle.START else CalibrationHandle.END
                    }

                    latestOnFocusedChange(handle)
                    latestOnDragStateChange(true)
                    var lastSeekMs = Long.MIN_VALUE
                    var lastSeekUptime = 0L

                    fun applyPositionAt(px: Float, forceSeek: Boolean) {
                        val cur = workingRange ?: return
                        val targetMs = xToMs(px)
                        val adjustStart = handle == CalibrationHandle.START
                        val clamped = SkipTimeline.clampRangeForCalibration(
                            kind = latestTab,
                            candidateStartMs = if (adjustStart) targetMs else cur.startMs,
                            candidateEndMs = if (adjustStart) cur.endMs else targetMs,
                            adjustStart = adjustStart,
                            durationMs = latestDuration,
                            siblingRange = latestSibling,
                        )
                        workingRange = clamped
                        latestOnRangeChange(clamped)

                        val previewMs = if (adjustStart) clamped.startMs else clamped.endMs
                        val now = SystemClock.uptimeMillis()
                        if (forceSeek || (previewMs != lastSeekMs && now - lastSeekUptime >= DRAG_SEEK_THROTTLE_MS)) {
                            lastSeekMs = previewMs
                            lastSeekUptime = now
                            latestOnPreviewSeek(previewMs)
                        }
                    }

                    applyPositionAt(down.position.x, forceSeek = false)

                    var lastX = down.position.x
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            change.consume()
                            lastX = change.position.x
                            applyPositionAt(lastX, forceSeek = false)
                        } else {
                            change.consume()
                            applyPositionAt(lastX, forceSeek = true)
                            break
                        }
                    }
                    latestOnDragStateChange(false)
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
                val frac = ((ms - window.startMs).toFloat() / window.spanMs).coerceIn(0f, 1f)
                return horizontalInsetPx + frac * usableW
            }

            // 底轨
            drawRoundRect(
                color = Color.White.copy(alpha = 0.20f),
                topLeft = Offset(horizontalInsetPx, trackTop),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )

            // 章节刻度（落在当前窗口内时提示参考点）
            for (chapter in chapters) {
                if (chapter.timeMs in (window.startMs + 1_000L) until window.endMs) {
                    val cx = msToX(chapter.timeMs)
                    drawLine(
                        color = Color.White.copy(alpha = 0.40f),
                        start = Offset(cx, trackTop - 2.dp.toPx()),
                        end = Offset(cx, trackTop + trackH + 2.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }

            // 当前播放头竖线
            if (playheadMs in window.startMs..window.endMs) {
                val px = msToX(playheadMs)
                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = Offset(px, trackTop - 4.dp.toPx()),
                    end = Offset(px, trackTop + trackH + 4.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }

            // 选中区间与左右手柄
            if (activeRange != null) {
                val sx = msToX(activeRange.startMs)
                val ex = msToX(activeRange.endMs)
                if (ex > sx) {
                    drawRect(
                        color = primary.copy(alpha = 0.65f),
                        topLeft = Offset(sx, trackTop),
                        size = Size(ex - sx, trackH),
                    )
                }

                val handleH = 26.dp.toPx()
                val handleTop = centerY - handleH / 2f
                val handleRadius = CornerRadius(handleWidthPx / 2f, handleWidthPx / 2f)

                listOf(
                    CalibrationHandle.START to sx,
                    CalibrationHandle.END to ex,
                ).forEach { (handle, hx) ->
                    val isFocused = handle == focusedHandle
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
                    // 手柄中心防滑竖线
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
}

@Composable
private fun CalibrationHeaderRow(
    activeTab: SkipSegmentKind,
    autoSkipEnabled: Boolean,
    canSave: Boolean,
    onSelectTab: (SkipSegmentKind) -> Unit,
    onToggleAutoSkip: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GyroChip(
            label = stringResource(R.string.skip_intro_title),
            selected = activeTab == SkipSegmentKind.INTRO,
            onClick = { onSelectTab(SkipSegmentKind.INTRO) },
        )
        GyroChip(
            label = stringResource(R.string.skip_outro_title),
            selected = activeTab == SkipSegmentKind.OUTRO,
            onClick = { onSelectTab(SkipSegmentKind.OUTRO) },
        )
        GyroChip(
            label = stringResource(R.string.skip_auto_title),
            selected = autoSkipEnabled,
            onClick = onToggleAutoSkip,
        )
        Spacer(modifier = Modifier.weight(1f))
        TextButton(
            onClick = onCancel,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = stringResource(R.string.action_cancel),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 13.sp,
            )
        }
        Button(
            onClick = onSave,
            enabled = canSave,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GyroColors.Primary,
                contentColor = Color.White,
                disabledContainerColor = Color.White.copy(alpha = 0.12f),
                disabledContentColor = Color.White.copy(alpha = 0.38f),
            ),
        ) {
            Text(
                text = stringResource(R.string.action_save),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CalibrationTransportAndNudgeRow(
    isPlaying: Boolean,
    currentPosMs: Long,
    durationMs: Long,
    activeTab: SkipSegmentKind,
    activeRange: SkipRange?,
    siblingRange: SkipRange?,
    focusedHandle: CalibrationHandle,
    onSelectHandle: (CalibrationHandle) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNudge: (Long) -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .clickable(onClick = onTogglePlayPause),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isPlaying) GyroIcons.Pause else GyroIcons.Play,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }

        Text(
            text = formatDuration(currentPosMs, padHours = durationMs >= 3_600_000L),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.88f),
        )

        if (activeRange != null) {
            HandleFocusChip(
                label = stringResource(R.string.skip_handle_start),
                selected = focusedHandle == CalibrationHandle.START,
                onClick = { onSelectHandle(CalibrationHandle.START) },
            )
            HandleFocusChip(
                label = stringResource(R.string.skip_handle_end),
                selected = focusedHandle == CalibrationHandle.END,
                onClick = { onSelectHandle(CalibrationHandle.END) },
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        NudgeChip("-5s") { onNudge(-5_000L) }
        NudgeChip("-1s") { onNudge(-1_000L) }
        NudgeChip("+1s") { onNudge(1_000L) }
        NudgeChip("+5s") { onNudge(5_000L) }

        if (activeRange != null) {
            NudgeChip(stringResource(R.string.action_clear), onClick = onClear)
        }
    }
}

@Composable
private fun CalibrationPresetsRow(
    activeTab: SkipSegmentKind,
    currentPosMs: Long,
    durationMs: Long,
    activeRange: SkipRange?,
    siblingRange: SkipRange?,
    onApplyRange: (SkipRange) -> Unit,
    onSelectHandle: (CalibrationHandle) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CalibrationActionChip(
            label = stringResource(R.string.skip_mark_start),
            enabled = durationMs > 0L,
            onClick = {
                val endMs = activeRange?.endMs ?: if (activeTab == SkipSegmentKind.INTRO) {
                    (currentPosMs + STANDARD_ANIME_INTRO_MS).coerceAtMost(durationMs)
                } else {
                    durationMs
                }
                val clamped = SkipTimeline.clampRangeForCalibration(
                    kind = activeTab,
                    candidateStartMs = currentPosMs,
                    candidateEndMs = endMs,
                    adjustStart = true,
                    durationMs = durationMs,
                    siblingRange = siblingRange,
                )
                onApplyRange(clamped)
                onSelectHandle(CalibrationHandle.START)
            },
        )
        CalibrationActionChip(
            label = stringResource(R.string.skip_mark_end),
            enabled = durationMs > 0L && currentPosMs > 0L,
            onClick = {
                val startMs = activeRange?.startMs ?: if (activeTab == SkipSegmentKind.INTRO) 0L else {
                    (currentPosMs - STANDARD_ANIME_INTRO_MS).coerceAtLeast(0L)
                }
                val clamped = SkipTimeline.clampRangeForCalibration(
                    kind = activeTab,
                    candidateStartMs = startMs,
                    candidateEndMs = currentPosMs,
                    adjustStart = false,
                    durationMs = durationMs,
                    siblingRange = siblingRange,
                )
                onApplyRange(clamped)
                onSelectHandle(CalibrationHandle.END)
            },
        )
        if (activeTab == SkipSegmentKind.INTRO) {
            CalibrationActionChip(
                label = stringResource(R.string.skip_preset_from_start),
                enabled = durationMs > 0L && currentPosMs > 0L,
                onClick = {
                    val clamped = SkipTimeline.clampRangeForCalibration(
                        kind = SkipSegmentKind.INTRO,
                        candidateStartMs = 0L,
                        candidateEndMs = currentPosMs,
                        adjustStart = false,
                        durationMs = durationMs,
                        siblingRange = siblingRange,
                    )
                    onApplyRange(clamped)
                    onSelectHandle(CalibrationHandle.END)
                },
            )
            CalibrationActionChip(
                label = stringResource(R.string.skip_preset_plus_90s),
                enabled = durationMs > currentPosMs,
                onClick = {
                    val clamped = SkipTimeline.clampRangeForCalibration(
                        kind = SkipSegmentKind.INTRO,
                        candidateStartMs = currentPosMs,
                        candidateEndMs = (currentPosMs + STANDARD_ANIME_INTRO_MS).coerceAtMost(durationMs),
                        adjustStart = false,
                        durationMs = durationMs,
                        siblingRange = siblingRange,
                    )
                    onApplyRange(clamped)
                    onSelectHandle(CalibrationHandle.END)
                },
            )
        } else {
            CalibrationActionChip(
                label = stringResource(R.string.skip_preset_to_end),
                enabled = durationMs > currentPosMs,
                onClick = {
                    val clamped = SkipTimeline.clampRangeForCalibration(
                        kind = SkipSegmentKind.OUTRO,
                        candidateStartMs = currentPosMs,
                        candidateEndMs = durationMs,
                        adjustStart = true,
                        durationMs = durationMs,
                        siblingRange = siblingRange,
                    )
                    onApplyRange(clamped)
                    onSelectHandle(CalibrationHandle.START)
                },
            )
        }
    }
}

@Composable
private fun HandleFocusChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) GyroColors.Primary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f),
        border = BorderStroke(
            width = 0.6.dp,
            color = if (selected) GyroColors.PrimaryLight else Color.Transparent,
        ),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) GyroColors.PrimaryLight else Color.White.copy(alpha = 0.68f),
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun NudgeChip(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.10f),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.88f),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun CalibrationActionChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = if (enabled) GyroColors.Primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
        border = BorderStroke(
            width = 0.6.dp,
            color = if (enabled) GyroColors.PrimaryLight.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f),
        ),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

private fun calibrationRangeOf(startMs: Long, endMs: Long): SkipRange? {
    if (startMs == UNSET_MS || endMs == UNSET_MS) return null
    return SkipRange.of(startMs, endMs)
}
