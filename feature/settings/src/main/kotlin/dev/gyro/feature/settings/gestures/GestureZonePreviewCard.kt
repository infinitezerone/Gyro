package dev.gyro.feature.settings.gestures

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.VerticalSwipeMode

/**
 * 16:9 手势区域实时示意图：随下方开关、左右互换与步长/倍速配置实时联动。
 */
@Composable
internal fun GestureZonePreviewCard(
    config: PlayerGestureConfig,
    modifier: Modifier = Modifier,
) {
    val isVolBright = config.verticalSwipeMode == VerticalSwipeMode.BRIGHTNESS_AND_VOLUME
    val leftVerticalTitle = when {
        !isVolBright -> stringResource(R.string.settings_gesture_vertical_mode_switch_video)
        config.swapVolumeAndBrightness -> stringResource(R.string.settings_gesture_volume)
        else -> stringResource(R.string.settings_gesture_brightness)
    }
    val leftVerticalEnabled = when {
        !isVolBright -> true
        config.swapVolumeAndBrightness -> config.isVolumeEnabled
        else -> config.isBrightnessEnabled
    }
    val rightVerticalTitle = when {
        !isVolBright -> stringResource(R.string.settings_gesture_vertical_mode_switch_video)
        config.swapVolumeAndBrightness -> stringResource(R.string.settings_gesture_brightness)
        else -> stringResource(R.string.settings_gesture_volume)
    }
    val rightVerticalEnabled = when {
        !isVolBright -> true
        config.swapVolumeAndBrightness -> config.isBrightnessEnabled
        else -> config.isVolumeEnabled
    }

    GyroSettingsGroup(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(GyroDimens.ContentInset)
                .aspectRatio(16f / 9f)
                .clip(GyroShapes.Chip)
                .background(GyroColors.Surface)
                .border(0.5.dp, GyroColors.PanelBorder, GyroShapes.Chip),
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                // 左区：亮度/音量（或切视频） + 左侧双击快退
                ZoneColumn(
                    verticalTitle = leftVerticalTitle,
                    verticalEnabled = leftVerticalEnabled,
                    doubleTapText = if (config.isDoubleTapSeekEnabled) {
                        "-${config.doubleTapSeekSeconds}s"
                    } else {
                        null
                    },
                    modifier = Modifier.weight(1f),
                )

                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(0.5.dp)
                        .background(GyroColors.PanelDivider),
                )

                // 中区：双击暂停/播放 + 水平拖动快进 + 长按倍速 + 双指缩放
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_gesture_double_tap_play),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(if (config.isDoubleTapPlayPauseEnabled) 1f else 0.3f),
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_gesture_seek),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.TextPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alpha(if (config.isSeekEnabled) 1f else 0.3f),
                        )
                        if (config.isLongPressSpeedEnabled) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(GyroColors.Primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.settings_gesture_speed_multiplier_val,
                                        config.longPressSpeed,
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = GyroColors.PrimaryLight,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.settings_gesture_zoom),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(if (config.isZoomEnabled) 1f else 0.25f),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(0.5.dp)
                        .background(GyroColors.PanelDivider),
                )

                // 右区：音量/亮度（或切视频） + 右侧双击快进
                ZoneColumn(
                    verticalTitle = rightVerticalTitle,
                    verticalEnabled = rightVerticalEnabled,
                    doubleTapText = if (config.isDoubleTapSeekEnabled) {
                        "+${config.doubleTapSeekSeconds}s"
                    } else {
                        null
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ZoneColumn(
    verticalTitle: String,
    verticalEnabled: Boolean,
    doubleTapText: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = verticalTitle,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(if (verticalEnabled) 1f else 0.3f),
        )

        if (doubleTapText != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = doubleTapText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.PrimaryLight,
                    maxLines = 1,
                )
            }
        } else {
            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}
