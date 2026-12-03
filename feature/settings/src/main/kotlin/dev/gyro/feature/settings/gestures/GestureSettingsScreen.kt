package dev.gyro.feature.settings.gestures

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.VerticalSwipeMode
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun GestureSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GestureSettingsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    GestureSettingsContent(
        isLoaded = uiState.isLoaded,
        gesturesEnabled = uiState.gesturesEnabled,
        onSetGesturesEnabled = viewModel::setGesturesEnabled,
        config = uiState.config,
        availableSeekSteps = uiState.availableSeekSteps,
        availableSpeedMultipliers = uiState.availableSpeedMultipliers,
        onBack = onBack,
        onSetVerticalSwipeMode = { viewModel.setVerticalSwipeMode(it) },
        onSetVolumeEnabled = { viewModel.setVolumeGestureEnabled(it) },
        onSetBrightnessEnabled = { viewModel.setBrightnessGestureEnabled(it) },
        onSetInvertSwipeDirections = { viewModel.setInvertSwipeDirections(it) },
        onSetVolumeSensitivity = { viewModel.setVolumeSensitivity(it) },
        onSetBrightnessSensitivity = { viewModel.setBrightnessSensitivity(it) },
        onSetSeekEnabled = { viewModel.setSeekGestureEnabled(it) },
        onSetSeekSensitivity = { viewModel.setSeekSensitivity(it) },
        onSetDoubleTapSeekEnabled = { viewModel.setDoubleTapSeekEnabled(it) },
        onSetDoubleTapSeekSeconds = { viewModel.setDoubleTapSeekSeconds(it) },
        onSetDoubleTapPlayPauseEnabled = { viewModel.setDoubleTapPlayPauseEnabled(it) },
        onSetLongPressSpeedEnabled = { viewModel.setLongPressSpeedEnabled(it) },
        onSetLongPressSpeedMultiplier = { viewModel.setLongPressSpeedMultiplier(it) },
        onSetPinchZoomEnabled = { viewModel.setPinchZoomEnabled(it) },
        onResetToDefault = { viewModel.resetToDefault() },
        modifier = modifier,
    )
}

@Composable
fun GestureSettingsContent(
    config: PlayerGestureConfig,
    availableSeekSteps: List<Int>,
    availableSpeedMultipliers: List<Float>,
    onBack: () -> Unit,
    onSetVolumeEnabled: (Boolean) -> Unit,
    onSetBrightnessEnabled: (Boolean) -> Unit,
    onSetInvertSwipeDirections: (Boolean) -> Unit,
    onSetVolumeSensitivity: (Float) -> Unit = {},
    onSetBrightnessSensitivity: (Float) -> Unit = {},
    onSetSeekEnabled: (Boolean) -> Unit,
    onSetSeekSensitivity: (Float) -> Unit = {},
    onSetDoubleTapSeekEnabled: (Boolean) -> Unit,
    onSetDoubleTapSeekSeconds: (Int) -> Unit,
    onSetDoubleTapPlayPauseEnabled: (Boolean) -> Unit,
    onSetLongPressSpeedEnabled: (Boolean) -> Unit,
    onSetLongPressSpeedMultiplier: (Float) -> Unit,
    onSetPinchZoomEnabled: (Boolean) -> Unit,
    onResetToDefault: () -> Unit,
    modifier: Modifier = Modifier,
    isLoaded: Boolean = true,
    gesturesEnabled: Boolean = true,
    onSetGesturesEnabled: (Boolean) -> Unit = {},
    onSetVerticalSwipeMode: (VerticalSwipeMode) -> Unit = {},
) {
    var showResetConfirmDialog by remember { mutableStateOf(false) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.gesture_settings_title),
                onBack = onBack,
                actions = {
                    GyroFloatingTopBarActionButton(
                        onClick = { showResetConfirmDialog = true },
                        icon = GyroIcons.RestartAlt,
                        contentDescription = stringResource(R.string.settings_gesture_reset_defaults),
                        tint = GyroColors.TextSecondary,
                    )
                },
            )
        },
    ) { contentPadding ->
        if (!isLoaded) return@GyroFloatingPageScaffold
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            item {
                GyroSettingsGroup {
                    GyroSwitchRow(
                        title = stringResource(R.string.settings_gestures_enabled),
                        icon = GyroIcons.Tune,
                        checked = gesturesEnabled,
                        onCheckedChange = onSetGesturesEnabled,
                    )
                }
            }

            item {
                GestureZonePreviewCard(
                    config = config,
                    gesturesEnabled = gesturesEnabled,
                )
            }

            if (gesturesEnabled) {

                // 1. 垂直滑动手势（分段选择模式 + 条件显示音量/亮度细项）
                item {
                val isVolBright = config.verticalSwipeMode == VerticalSwipeMode.BRIGHTNESS_AND_VOLUME
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_gesture_group_vertical))
                    GyroSettingsGroup {
                        GyroSectionHeader(
                            title = stringResource(R.string.settings_gesture_vertical_mode),
                            horizontalPadding = GyroDimens.ContentInset,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        GyroSegmentedControl(
                            options = listOf(
                                stringResource(R.string.settings_gesture_vertical_mode_vol_bright),
                                stringResource(R.string.settings_gesture_vertical_mode_switch_video),
                            ),
                            selectedIndex = if (isVolBright) 0 else 1,
                            onSelect = { idx ->
                                onSetVerticalSwipeMode(
                                    if (idx == 0) {
                                        VerticalSwipeMode.BRIGHTNESS_AND_VOLUME
                                    } else {
                                        VerticalSwipeMode.SWITCH_VIDEO
                                    },
                                )
                            },
                            modifier = Modifier.padding(
                                start = GyroDimens.ContentInset,
                                end = GyroDimens.ContentInset,
                                top = 4.dp,
                                bottom = 12.dp,
                            ),
                        )

                        AnimatedVisibility(
                            visible = isVolBright,
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                        ) {
                            Column {
                                GyroGroupDivider()
                                GyroSwitchRow(
                                    title = stringResource(R.string.settings_gesture_volume),
                                    checked = config.isVolumeEnabled,
                                    onCheckedChange = onSetVolumeEnabled,
                                )
                                GyroGroupDivider()
                                GyroSwitchRow(
                                    title = stringResource(R.string.settings_gesture_brightness),
                                    checked = config.isBrightnessEnabled,
                                    onCheckedChange = onSetBrightnessEnabled,
                                )
                                GyroGroupDivider()
                                GyroSwitchRow(
                                    title = stringResource(R.string.settings_gesture_swap_sides),
                                    checked = config.swapVolumeAndBrightness,
                                    onCheckedChange = onSetInvertSwipeDirections,
                                )
                                GyroGroupDivider()
                                var previewVolumeSens by remember(config.volumeSensitivity) {
                                    mutableFloatStateOf(config.volumeSensitivity)
                                }
                                GyroFineTuneSliderRow(
                                    label = stringResource(R.string.settings_gesture_volume_sensitivity),
                                    valueText = stringResource(
                                        R.string.settings_gesture_sensitivity_val,
                                        previewVolumeSens,
                                    ),
                                    value = previewVolumeSens,
                                    valueRange = SENSITIVITY_RANGE,
                                    step = SENSITIVITY_STEP,
                                    snapValue = 1f,
                                    snapThreshold = 0.03f,
                                    isModified = abs(previewVolumeSens - 1f) > 0.01f,
                                    onValueChange = { raw -> previewVolumeSens = quantizeSensitivity(raw) },
                                    onValueChangeFinished = { raw ->
                                        onSetVolumeSensitivity(quantizeSensitivity(raw))
                                    },
                                )
                                GyroGroupDivider()
                                var previewBrightnessSens by remember(config.brightnessSensitivity) {
                                    mutableFloatStateOf(config.brightnessSensitivity)
                                }
                                GyroFineTuneSliderRow(
                                    label = stringResource(R.string.settings_gesture_brightness_sensitivity),
                                    valueText = stringResource(
                                        R.string.settings_gesture_sensitivity_val,
                                        previewBrightnessSens,
                                    ),
                                    value = previewBrightnessSens,
                                    valueRange = SENSITIVITY_RANGE,
                                    step = SENSITIVITY_STEP,
                                    snapValue = 1f,
                                    snapThreshold = 0.03f,
                                    isModified = abs(previewBrightnessSens - 1f) > 0.01f,
                                    onValueChange = { raw -> previewBrightnessSens = quantizeSensitivity(raw) },
                                    onValueChangeFinished = { raw ->
                                        onSetBrightnessSensitivity(quantizeSensitivity(raw))
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 2. 水平与快进手势（开启双击快进时直接展开就地步长芯片，关闭即收起）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_gesture_group_horizontal))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gesture_seek),
                            checked = config.isSeekEnabled,
                            onCheckedChange = onSetSeekEnabled,
                        )
                        AnimatedVisibility(
                            visible = config.isSeekEnabled,
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                        ) {
                            Column {
                                GyroGroupDivider()
                                var previewSeekSens by remember(config.seekSensitivity) {
                                    mutableFloatStateOf(config.seekSensitivity)
                                }
                                GyroFineTuneSliderRow(
                                    label = stringResource(R.string.settings_gesture_seek_sensitivity),
                                    valueText = stringResource(
                                        R.string.settings_gesture_sensitivity_val,
                                        previewSeekSens,
                                    ),
                                    value = previewSeekSens,
                                    valueRange = SENSITIVITY_RANGE,
                                    step = SENSITIVITY_STEP,
                                    snapValue = 1f,
                                    snapThreshold = 0.03f,
                                    isModified = abs(previewSeekSens - 1f) > 0.01f,
                                    onValueChange = { raw -> previewSeekSens = quantizeSensitivity(raw) },
                                    onValueChangeFinished = { raw ->
                                        onSetSeekSensitivity(quantizeSensitivity(raw))
                                    },
                                )
                            }
                        }
                        GyroGroupDivider()
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gesture_double_tap_seek),
                            checked = config.isDoubleTapSeekEnabled,
                            onCheckedChange = onSetDoubleTapSeekEnabled,
                        )
                        AnimatedVisibility(
                            visible = config.isDoubleTapSeekEnabled,
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                        ) {
                            Column {
                                GyroGroupDivider()
                                GyroSectionHeader(
                                    title = stringResource(R.string.settings_gesture_seek_seconds),
                                    horizontalPadding = GyroDimens.ContentInset,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                                GyroSegmentedControl(
                                    options = availableSeekSteps.map {
                                        stringResource(R.string.settings_gesture_seek_seconds_val, it)
                                    },
                                    selectedIndex = availableSeekSteps.indexOf(config.doubleTapSeekSeconds)
                                        .coerceAtLeast(0),
                                    onSelect = { idx ->
                                        onSetDoubleTapSeekSeconds(availableSeekSteps[idx])
                                    },
                                    modifier = Modifier.padding(
                                        start = GyroDimens.ContentInset,
                                        end = GyroDimens.ContentInset,
                                        top = 4.dp,
                                        bottom = 12.dp,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // 3. 播放控制手势（开启长按倍速时直接展开就地倍速芯片，关闭即收起）
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_gesture_group_playback))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gesture_double_tap_play),
                            checked = config.isDoubleTapPlayPauseEnabled,
                            onCheckedChange = onSetDoubleTapPlayPauseEnabled,
                        )
                        GyroGroupDivider()
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gesture_long_press_speed),
                            checked = config.isLongPressSpeedEnabled,
                            onCheckedChange = onSetLongPressSpeedEnabled,
                        )
                        AnimatedVisibility(
                            visible = config.isLongPressSpeedEnabled,
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                        ) {
                            Column {
                                GyroGroupDivider()
                                GyroSectionHeader(
                                    title = stringResource(R.string.settings_gesture_speed_multiplier),
                                    horizontalPadding = GyroDimens.ContentInset,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                                GyroSegmentedControl(
                                    options = availableSpeedMultipliers.map {
                                        stringResource(R.string.settings_gesture_speed_multiplier_val, it)
                                    },
                                    // 存储值不在档位里时收敛到最近档，避免退化成高亮第一档
                                    // （UI 显示 1.5x、实际仍按原值播放）。
                                    selectedIndex = availableSpeedMultipliers.indexOf(
                                        PlaybackSpeed.nearest(config.longPressSpeed, availableSpeedMultipliers),
                                    ),
                                    onSelect = { idx ->
                                        onSetLongPressSpeedMultiplier(availableSpeedMultipliers[idx])
                                    },
                                    modifier = Modifier.padding(
                                        start = GyroDimens.ContentInset,
                                        end = GyroDimens.ContentInset,
                                        top = 4.dp,
                                        bottom = 12.dp,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // 4. 高级手势
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_gesture_group_advanced))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_gesture_zoom),
                            checked = config.isZoomEnabled,
                            onCheckedChange = onSetPinchZoomEnabled,
                        )
                    }
                }
            }
            }
        }
    }

    // 破坏性重置保留二次确认对话框
    if (showResetConfirmDialog) {
        GyroConfirmDialog(
            title = stringResource(R.string.settings_gesture_reset_dialog_title),
            message = stringResource(R.string.settings_gesture_reset_dialog_desc),
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = {
                onResetToDefault()
                showResetConfirmDialog = false
            },
            onDismiss = { showResetConfirmDialog = false },
            isDestructive = true,
        )
    }
}

/**
 * Sensitivity is a multiplier on the calibrated travel of each gesture, so the range is symmetric
 * around the tuned default: 0.5x is a deliberately deliberate drag, 1.5x covers twice the timeline
 * per swipe.
 */
private val SENSITIVITY_RANGE = 0.5f..1.5f
private const val SENSITIVITY_STEP = 0.1f

/** The slider reports continuous values; config is stored in one decimal so it round-trips as text. */
private fun quantizeSensitivity(raw: Float): Float =
    ((raw.coerceIn(SENSITIVITY_RANGE.start, SENSITIVITY_RANGE.endInclusive) * 10f).roundToInt() / 10f)
