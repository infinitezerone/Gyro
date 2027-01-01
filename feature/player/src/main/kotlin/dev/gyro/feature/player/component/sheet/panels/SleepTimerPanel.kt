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
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.control.GyroWheelPicker
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerSleepTimerUiState
import java.util.Locale

private const val MAX_WHEEL_HOURS = 12
private const val DEFAULT_CUSTOM_MINUTES = 45
private val WHEEL_ITEM_HEIGHT = 44.dp
private const val WHEEL_VISIBLE_COUNT = 3
private val PRESET_MINUTES = listOf(15, 30, 60)

/**
 * 'Sleep timer' focused subpage:
 * A clear single-choice preset list on top (off / 15 / 30 / 60 minutes / after this episode),
 * and a 'Custom' entry row at the bottom that closes the current sheet and opens a separate wheel time picker sheet.
 */
@Composable
internal fun SleepTimerPanelContent(
    state: PlayerSleepTimerUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val afterDuration = state.mode as? SleepTimerMode.AfterDuration
    val matchesPreset = afterDuration != null && PRESET_MINUTES.any { minutes ->
        if (afterDuration.initialMinutes > 0) {
            afterDuration.initialMinutes == minutes
        } else {
            state.secondsRemaining in (minutes * 60 - 5L)..(minutes * 60L)
        }
    }
    val isCustomTimer = afterDuration != null &&
        state.secondsRemaining > 0L && !matchesPreset
    val timerStatusText = formatSleepTimerBadge(state.mode, state.secondsRemaining)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        GyroSettingsGroup {
            GyroRadioRow(
                title = stringResource(R.string.sleep_timer_off),
                selected = state.mode is SleepTimerMode.Off,
                onClick = { callbacks.onSetSleepTimer(0) },
            )

            listOf(
                15 to stringResource(R.string.sleep_timer_15m),
                30 to stringResource(R.string.sleep_timer_30m),
                60 to stringResource(R.string.sleep_timer_60m),
            ).forEach { (minutes, label) ->
                GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                val isSelected = afterDuration != null && if (afterDuration.initialMinutes > 0) {
                    afterDuration.initialMinutes == minutes
                } else {
                    state.secondsRemaining in (minutes * 60 - 5L)..(minutes * 60L)
                }
                GyroRadioRow(
                    title = label,
                    selected = isSelected,
                    onClick = { callbacks.onSetSleepTimer(minutes) },
                )
            }

            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
            GyroRadioRow(
                title = stringResource(R.string.sleep_timer_end_of_episode),
                selected = state.mode is SleepTimerMode.EndOfCurrentEpisode,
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
                    // Centered selection highlight bar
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

                    // Top and bottom fade masks for wheel depth, without blocking taps or scroll gestures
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
internal fun formatSleepTimerBadge(
    mode: SleepTimerMode,
    remainingSeconds: Long,
): String = when (mode) {
    is SleepTimerMode.EndOfCurrentEpisode -> stringResource(R.string.sleep_timer_end_of_episode_badge)
    is SleepTimerMode.AfterDuration -> {
        val rem = remainingSeconds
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
