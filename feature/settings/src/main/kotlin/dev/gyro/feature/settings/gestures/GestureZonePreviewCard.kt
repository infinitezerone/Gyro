package dev.gyro.feature.settings.gestures

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.VerticalSwipeMode

/**
 * 极简三区手势示意图（左区 / 中区 / 右区），只展示当前已启用的空间热区。
 */
@Composable
internal fun GestureZonePreviewCard(
    config: PlayerGestureConfig,
    modifier: Modifier = Modifier,
    gesturesEnabled: Boolean = true,
) {
    val isVolBright = config.verticalSwipeMode == VerticalSwipeMode.BRIGHTNESS_AND_VOLUME
    val leftVerticalTitle = when {
        !isVolBright -> null
        config.swapVolumeAndBrightness -> stringResource(R.string.settings_gesture_volume)
        else -> stringResource(R.string.settings_gesture_brightness)
    }
    val leftVerticalIcon = when {
        !isVolBright -> null
        config.swapVolumeAndBrightness -> GyroIcons.VolumeHigh
        else -> GyroIcons.Brightness
    }
    val leftVerticalEnabled = isVolBright &&
        if (config.swapVolumeAndBrightness) config.isVolumeEnabled else config.isBrightnessEnabled

    val rightVerticalTitle = when {
        !isVolBright -> null
        config.swapVolumeAndBrightness -> stringResource(R.string.settings_gesture_brightness)
        else -> stringResource(R.string.settings_gesture_volume)
    }
    val rightVerticalIcon = when {
        !isVolBright -> null
        config.swapVolumeAndBrightness -> GyroIcons.Brightness
        else -> GyroIcons.VolumeHigh
    }
    val rightVerticalEnabled = isVolBright &&
        if (config.swapVolumeAndBrightness) config.isBrightnessEnabled else config.isVolumeEnabled

    val centerSecondarySummary = buildList {
        if (config.isDoubleTapPlayPauseEnabled) {
            add(stringResource(R.string.settings_gesture_double_tap_play))
        }
        if (config.isLongPressSpeedEnabled) {
            add(stringResource(R.string.settings_gesture_speed_multiplier_val, config.longPressSpeed))
        }
    }.joinToString(" · ")

    GyroSettingsGroup(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(GyroDimens.ContentInset)
                .height(124.dp)
                .alpha(if (gesturesEnabled) 1f else 0.45f)
                .clip(GyroShapes.Chip)
                .background(GyroColors.Surface)
                .border(GyroDimens.HairlineBorder, GyroColors.PanelBorder, GyroShapes.Chip),
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                SideZoneColumn(
                    verticalTitle = if (leftVerticalEnabled) leftVerticalTitle else null,
                    verticalIcon = if (leftVerticalEnabled) leftVerticalIcon else null,
                    doubleTapText = if (config.isDoubleTapSeekEnabled) {
                        "-${config.doubleTapSeekSeconds}s"
                    } else {
                        null
                    },
                    modifier = Modifier.weight(1f),
                )

                VerticalZoneDivider()

                CenterZoneColumn(
                    primaryText = when {
                        !isVolBright -> stringResource(R.string.settings_gesture_vertical_mode_switch_video)
                        config.isSeekEnabled -> stringResource(R.string.settings_gesture_seek)
                        else -> null
                    },
                    secondaryText = centerSecondarySummary.takeIf { it.isNotEmpty() },
                    modifier = Modifier.weight(1.2f),
                )

                VerticalZoneDivider()

                SideZoneColumn(
                    verticalTitle = if (rightVerticalEnabled) rightVerticalTitle else null,
                    verticalIcon = if (rightVerticalEnabled) rightVerticalIcon else null,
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
private fun VerticalZoneDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(GyroDimens.HairlineBorder)
            .background(GyroColors.PanelDivider),
    )
}

@Composable
private fun SideZoneColumn(
    verticalTitle: String?,
    verticalIcon: ImageVector?,
    doubleTapText: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(
                horizontal = GyroDimens.PreviewPaddingHorizontal,
                vertical = GyroDimens.PreviewPaddingVertical,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap, Alignment.CenterVertically),
    ) {
        if (verticalTitle != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(GyroDimens.CompactGap),
            ) {
                if (verticalIcon != null) {
                    Icon(
                        imageVector = verticalIcon,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(GyroDimens.IconInline),
                    )
                }
                Text(
                    text = verticalTitle,
                    style = GyroTypography.Caption,
                    color = GyroColors.TextPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (doubleTapText != null) {
            Text(
                text = doubleTapText,
                style = GyroTypography.Badge,
                color = GyroColors.PrimaryLight,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CenterZoneColumn(
    primaryText: String?,
    secondaryText: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(
                horizontal = GyroDimens.PreviewPaddingHorizontal,
                vertical = GyroDimens.PreviewPaddingVertical,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap, Alignment.CenterVertically),
    ) {
        if (primaryText != null) {
            Text(
                text = primaryText,
                style = GyroTypography.Caption,
                color = GyroColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (secondaryText != null) {
            Text(
                text = secondaryText,
                style = GyroTypography.Badge,
                color = GyroColors.TextMuted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
