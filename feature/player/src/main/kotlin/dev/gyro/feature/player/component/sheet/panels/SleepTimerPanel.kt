package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroWheelPicker
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import java.util.Locale

private const val MAX_WHEEL_HOURS = 12
private const val DEFAULT_CUSTOM_MINUTES = 45
private val WHEEL_ITEM_HEIGHT = 44.dp
private const val WHEEL_VISIBLE_COUNT = 3
private val PRESET_MINUTES = listOf(15, 30, 60)

/**
 * 「定时关闭」专注二级页：
 * 上方为清晰的单选预设列表（关闭 / 15 / 30 / 60 分钟 / 播完本集），
 * 最底部为「自定义」入口行，点击后关闭当前抽屉并弹出独立滚轮时间选择器抽屉。
 */
@Composable
internal fun SleepTimerPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val timerActive = state.sleepTimerMode !is SleepTimerMode.Off
    val timerStatusText = formatSleepTimerBadge(state)
    val matchesPreset = PRESET_MINUTES.any { minutes ->
        state.sleepTimerMode is SleepTimerMode.AfterDuration &&
            state.sleepTimerSecondsRemaining in (minutes * 60 - 5L)..(minutes * 60L)
    }
    val isCustomTimer = state.sleepTimerMode is SleepTimerMode.AfterDuration &&
        state.sleepTimerSecondsRemaining > 0L && !matchesPreset

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        if (timerActive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(PlayerR.string.sleep_timer_presets_section),
                    style = GyroTypography.SectionHeader,
                    color = GyroColors.TextSecondary,
                )
                Text(
                    text = timerStatusText,
                    style = GyroTypography.SectionHeader.merge(
                        TextStyle(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                    ),
                    color = GyroColors.PrimaryLight,
                )
            }
        }

        GyroSettingsGroup {
            GyroRadioRow(
                title = stringResource(R.string.sleep_timer_off),
                selected = state.sleepTimerMode is SleepTimerMode.Off,
                onClick = { callbacks.onSetSleepTimer(0) },
            )

            listOf(
                15 to stringResource(R.string.sleep_timer_15m),
                30 to stringResource(R.string.sleep_timer_30m),
                60 to stringResource(R.string.sleep_timer_60m),
            ).forEach { (minutes, label) ->
                GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                val isSelected = state.sleepTimerMode is SleepTimerMode.AfterDuration &&
                    state.sleepTimerSecondsRemaining in (minutes * 60 - 5L)..(minutes * 60L)
                GyroRadioRow(
                    title = label,
                    selected = isSelected,
                    onClick = { callbacks.onSetSleepTimer(minutes) },
                )
            }

            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
            GyroRadioRow(
                title = stringResource(R.string.sleep_timer_end_of_episode),
                selected = state.sleepTimerMode is SleepTimerMode.EndOfCurrentEpisode,
                onClick = callbacks.onSetSleepTimerEndOfEpisode,
            )

            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
            GyroNavigationRow(
                title = stringResource(R.string.sleep_timer_custom),
                value = if (isCustomTimer) timerStatusText else "",
                valueHighlighted = isCustomTimer,
                onClick = callbacks.onOpenCustomSleepTimer,
            )
        }
    }
}

internal fun resolveCustomSleepTimerInitialMinutes(
    mode: SleepTimerMode,
    remainingSeconds: Long,
): Int = if (mode is SleepTimerMode.AfterDuration && remainingSeconds > 0L) {
    ((remainingSeconds + 59L) / 60L)
        .toInt()
        .coerceIn(1, MAX_WHEEL_HOURS * 60 + 59)
} else {
    DEFAULT_CUSTOM_MINUTES
}

@Composable
internal fun SleepTimerCustomWheelSheet(
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var selectedHours by rememberSaveable { mutableIntStateOf(initialMinutes / 60) }
    var selectedMinutes by rememberSaveable { mutableIntStateOf(initialMinutes % 60) }
    val wheelTotalMinutes = selectedHours * 60 + selectedMinutes

    val hourOptions = remember {
        (0..MAX_WHEEL_HOURS).map { String.format(Locale.US, "%02d", it) }
    }
    val minuteOptions = remember {
        (0..59).map { String.format(Locale.US, "%02d", it) }
    }

    val summaryText = when {
        selectedHours > 0 -> stringResource(
            R.string.sleep_timer_custom_approx_hours_mins,
            selectedHours,
            selectedMinutes,
        )
        selectedMinutes > 0 -> stringResource(
            R.string.sleep_timer_custom_approx_mins,
            selectedMinutes,
        )
        else -> stringResource(R.string.sleep_timer_minutes_format, 0)
    }

    GyroBottomSheet(
        title = stringResource(R.string.sleep_timer_custom_dialog_title),
        subtitle = summaryText,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            GyroSettingsGroup {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
                ) {
                    // 居中选中高亮条
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .height(WHEEL_ITEM_HEIGHT)
                            .clip(GyroShapes.Chip)
                            .background(GyroColors.PanelTrack.copy(alpha = 0.72f)),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        WheelUnitColumn(
                            items = hourOptions,
                            selectedIndex = selectedHours,
                            onSelectedIndexChange = { selectedHours = it },
                            unitLabel = stringResource(PlayerR.string.sleep_timer_hours_unit),
                            modifier = Modifier.weight(1f),
                        )

                        Text(
                            text = ":",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )

                        WheelUnitColumn(
                            items = minuteOptions,
                            selectedIndex = selectedMinutes,
                            onSelectedIndexChange = { selectedMinutes = it },
                            unitLabel = stringResource(R.string.sleep_timer_custom_unit),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // 上下淡出遮罩，强化滚轮景深，不拦截点击/滑动手势
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(28.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(GyroColors.PanelCard, Color.Transparent),
                                ),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(28.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, GyroColors.PanelCard),
                                ),
                            ),
                    )
                }
            }

            Button(
                onClick = {
                    if (wheelTotalMinutes > 0) {
                        onConfirm(wheelTotalMinutes)
                    }
                },
                enabled = wheelTotalMinutes > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = GyroColors.OnPrimary,
                    disabledContainerColor = GyroColors.PanelTrack,
                    disabledContentColor = GyroColors.TextMuted,
                ),
                shape = GyroShapes.Chip,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset)
                    .height(44.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_start_timer),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun WheelUnitColumn(
    items: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    unitLabel: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        GyroWheelPicker(
            items = items,
            selectedIndex = selectedIndex,
            onSelectedIndexChange = onSelectedIndexChange,
            visibleCount = WHEEL_VISIBLE_COUNT,
            itemHeight = WHEEL_ITEM_HEIGHT,
            modifier = Modifier.width(64.dp),
        )
        Spacer(modifier = Modifier.width(2.dp))
        Text(
            text = unitLabel,
            fontSize = 13.sp,
            color = GyroColors.TextSecondary,
        )
    }
}

@Composable
internal fun formatSleepTimerBadge(state: PlayerSheetUiState): String = when (state.sleepTimerMode) {
    is SleepTimerMode.EndOfCurrentEpisode -> stringResource(R.string.sleep_timer_end_of_episode_badge)
    is SleepTimerMode.AfterDuration -> {
        val rem = state.sleepTimerSecondsRemaining
        val hours = rem / 3600L
        val minutes = (rem % 3600L) / 60L
        val seconds = rem % 60L
        if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
    SleepTimerMode.Off -> ""
}
