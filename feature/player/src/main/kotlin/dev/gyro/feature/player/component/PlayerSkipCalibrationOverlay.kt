package dev.gyro.feature.player.component

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.PlayerScrubState

private const val UNSET_MS = -1L
private const val STANDARD_ANIME_INTRO_MS = 90_000L

/**
 * 画上实时标定条（底部悬浮半透明卡片）：
 * 不遮挡正片区域，边看/边拖进度/边微调，随时把当前画面位置设为片头或片尾端点。
 * 本地与网络视频（SMB / WebDAV / HTTP）统一通过实时倍速/定位与区间模型工作。
 */
@Composable
internal fun PlayerSkipCalibrationOverlay(
    existingProfile: SkipProfile?,
    autoSkipEnabled: Boolean,
    skipCalibrationAvailable: Boolean,
    isPlaying: Boolean,
    timePosMsProvider: () -> Long,
    durationMs: Long,
    bufferedPosMsProvider: () -> Long,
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
    var introStart by rememberSaveable { mutableLongStateOf(existingProfile?.intro?.startMs ?: UNSET_MS) }
    var introEnd by rememberSaveable { mutableLongStateOf(existingProfile?.intro?.endMs ?: UNSET_MS) }
    var outroStart by rememberSaveable { mutableLongStateOf(existingProfile?.outro?.startMs ?: UNSET_MS) }
    var outroEnd by rememberSaveable { mutableLongStateOf(existingProfile?.outro?.endMs ?: UNSET_MS) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val draftIntro = calibrationRangeOf(introStart, introEnd)
    val draftOutro = calibrationRangeOf(outroStart, outroEnd)
    val dirty = draftIntro != existingProfile?.intro || draftOutro != existingProfile?.outro
    val canSave = skipCalibrationAvailable && dirty &&
        (draftIntro != null || draftOutro != null || existingProfile != null)

    val scrubState = remember { PlayerScrubState() }
    val currentPos = timePosMsProvider().coerceAtLeast(0L)
    val displayPos = if (scrubState.isActive && durationMs > 0L) {
        (scrubState.fraction * durationMs).toLong()
    } else {
        currentPos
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
        color = Color(0xE814171E),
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
                onSelectTab = { activeTab = it },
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

            // 实时进度条 + 端点微调按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onTogglePlayPause),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) GyroIcons.Pause else GyroIcons.Play,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Text(
                    text = formatDuration(displayPos, padHours = durationMs >= 3_600_000L),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                PlayerScrubBar(
                    timePosMs = displayPos,
                    durationMs = durationMs,
                    bufferedPosMs = bufferedPosMsProvider(),
                    scrubState = scrubState,
                    onSeekToFraction = { frac ->
                        if (durationMs > 0L) {
                            onSeekToMs((frac * durationMs).toLong().coerceIn(0L, durationMs))
                        }
                    },
                    chapters = chapters,
                    skipIntroRange = draftIntro,
                    skipOutroRange = draftOutro,
                    enablePreciseSeekPullUp = false,
                    modifier = Modifier.weight(1f),
                )

                Text(
                    text = formatDuration(durationMs, padHours = durationMs >= 3_600_000L),
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                )
            }

            // 当前段范围摘要 + 微调步进
            val activeStart = if (activeTab == SkipSegmentKind.INTRO) introStart else outroStart
            val activeEnd = if (activeTab == SkipSegmentKind.INTRO) introEnd else outroEnd
            val activeRangeText = if (activeStart != UNSET_MS || activeEnd != UNSET_MS) {
                val startText = if (activeStart == UNSET_MS) "?" else formatDuration(activeStart)
                val endText = if (activeEnd == UNSET_MS) "?" else formatDuration(activeEnd)
                "$startText → $endText"
            } else {
                stringResource(R.string.skip_range_unset)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = activeRangeText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (activeStart != UNSET_MS && activeEnd != UNSET_MS && activeEnd > activeStart) {
                        GyroColors.PrimaryLight
                    } else {
                        Color.White.copy(alpha = 0.72f)
                    },
                    modifier = Modifier.weight(1f),
                )
                NudgeChip("-5s") { onSeekToMs((currentPos - 5_000L).coerceAtLeast(0L)) }
                NudgeChip("-1s") { onSeekToMs((currentPos - 1_000L).coerceAtLeast(0L)) }
                NudgeChip("+1s") {
                    val max = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                    onSeekToMs((currentPos + 1_000L).coerceAtMost(max))
                }
                NudgeChip("+5s") {
                    val max = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                    onSeekToMs((currentPos + 5_000L).coerceAtMost(max))
                }
                if (activeStart != UNSET_MS || activeEnd != UNSET_MS) {
                    TextButton(
                        onClick = {
                            if (activeTab == SkipSegmentKind.INTRO) {
                                introStart = UNSET_MS
                                introEnd = UNSET_MS
                            } else {
                                outroStart = UNSET_MS
                                outroEnd = UNSET_MS
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_clear),
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                }
            }

            // 标记与语义一键预设行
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
                        if (activeTab == SkipSegmentKind.INTRO) introStart = currentPos else outroStart = currentPos
                    },
                )
                CalibrationActionChip(
                    label = stringResource(R.string.skip_mark_end),
                    enabled = durationMs > 0L && currentPos > 0L,
                    onClick = {
                        if (activeTab == SkipSegmentKind.INTRO) introEnd = currentPos else outroEnd = currentPos
                    },
                )
                if (activeTab == SkipSegmentKind.INTRO) {
                    CalibrationActionChip(
                        label = stringResource(R.string.skip_preset_from_start),
                        enabled = durationMs > 0L && currentPos > 0L,
                        onClick = {
                            introStart = 0L
                            introEnd = currentPos
                        },
                    )
                    CalibrationActionChip(
                        label = stringResource(R.string.skip_preset_plus_90s),
                        enabled = durationMs > currentPos,
                        onClick = {
                            introStart = currentPos
                            introEnd = (currentPos + STANDARD_ANIME_INTRO_MS).coerceAtMost(durationMs)
                        },
                    )
                } else {
                    CalibrationActionChip(
                        label = stringResource(R.string.skip_preset_to_end),
                        enabled = durationMs > currentPos,
                        onClick = {
                            outroStart = currentPos
                            outroEnd = durationMs
                        },
                    )
                }
            }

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
