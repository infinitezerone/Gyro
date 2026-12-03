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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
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
 * 16:9 手势区域实时示意图：随下方总开关、左右互换与步长/倍速配置实时联动。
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
    val leftVerticalEnabled = when {
        !isVolBright -> false
        config.swapVolumeAndBrightness -> config.isVolumeEnabled
        else -> config.isBrightnessEnabled
    }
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
    val rightVerticalEnabled = when {
        !isVolBright -> false
        config.swapVolumeAndBrightness -> config.isBrightnessEnabled
        else -> config.isVolumeEnabled
    }

    GyroSettingsGroup(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(GyroDimens.ContentInset)
                .aspectRatio(16f / 9f)
                .alpha(if (gesturesEnabled) 1f else 0.45f)
                .clip(GyroShapes.Chip)
                .background(GyroColors.Surface)
                .border(GyroDimens.HairlineBorder, GyroColors.PanelBorder, GyroShapes.Chip),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (!isVolBright) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = GyroDimens.PreviewPaddingHorizontal,
                                vertical = GyroDimens.BadgePaddingVertical,
                            ),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = GyroIcons.UnfoldMore,
                            contentDescription = null,
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(GyroDimens.IconInline),
                        )
                        Spacer(modifier = Modifier.width(GyroDimens.CompactGap))
                        Text(
                            text = stringResource(R.string.settings_gesture_vertical_mode_switch_video),
                            style = GyroTypography.Caption,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HorizontalDivider(
                        thickness = GyroDimens.HairlineBorder,
                        color = GyroColors.PanelDivider,
                    )
                }

                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    ZoneColumn(
                        verticalTitle = leftVerticalTitle,
                        verticalIcon = leftVerticalIcon,
                        verticalEnabled = leftVerticalEnabled,
                        doubleTapText = if (config.isDoubleTapSeekEnabled) {
                            "-${config.doubleTapSeekSeconds}s"
                        } else {
                            null
                        },
                        doubleTapIcon = GyroIcons.FastRewind,
                        modifier = Modifier.weight(1f),
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(GyroDimens.HairlineBorder)
                            .background(GyroColors.PanelDivider),
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(
                                horizontal = GyroDimens.PreviewPaddingHorizontal,
                                vertical = GyroDimens.PreviewPaddingVertical,
                            ),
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
                            verticalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_gesture_seek),
                                style = GyroTypography.Caption,
                                color = GyroColors.TextPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alpha(if (config.isSeekEnabled) 1f else 0.3f),
                            )
                            if (config.isLongPressSpeedEnabled) {
                                Row(
                                    modifier = Modifier
                                        .clip(GyroShapes.Badge)
                                        .background(GyroColors.Primary.copy(alpha = 0.14f))
                                        .padding(
                                            horizontal = GyroDimens.BadgePaddingHorizontal,
                                            vertical = GyroDimens.BadgePaddingVertical,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(GyroDimens.CompactGap),
                                ) {
                                    Icon(
                                        imageVector = GyroIcons.Speed,
                                        contentDescription = null,
                                        tint = GyroColors.PrimaryLight,
                                        modifier = Modifier.size(GyroDimens.IconInline),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.settings_gesture_speed_multiplier_val,
                                            config.longPressSpeed,
                                        ),
                                        style = GyroTypography.Badge,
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
                            .width(GyroDimens.HairlineBorder)
                            .background(GyroColors.PanelDivider),
                    )

                    ZoneColumn(
                        verticalTitle = rightVerticalTitle,
                        verticalIcon = rightVerticalIcon,
                        verticalEnabled = rightVerticalEnabled,
                        doubleTapText = if (config.isDoubleTapSeekEnabled) {
                            "+${config.doubleTapSeekSeconds}s"
                        } else {
                            null
                        },
                        doubleTapIcon = GyroIcons.FastForward,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoneColumn(
    verticalTitle: String?,
    verticalIcon: ImageVector?,
    verticalEnabled: Boolean,
    doubleTapText: String?,
    doubleTapIcon: ImageVector,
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
        verticalArrangement = if (verticalTitle != null) {
            Arrangement.SpaceBetween
        } else {
            Arrangement.Center
        },
    ) {
        if (verticalTitle != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(GyroDimens.CompactGap),
                modifier = Modifier.alpha(if (verticalEnabled) 1f else 0.3f),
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
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (doubleTapText != null) {
            Row(
                modifier = Modifier
                    .clip(GyroShapes.Badge)
                    .background(GyroColors.Primary.copy(alpha = 0.14f))
                    .padding(
                        horizontal = GyroDimens.BadgePaddingHorizontal,
                        vertical = GyroDimens.BadgePaddingVertical,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(GyroDimens.CompactGap),
            ) {
                Icon(
                    imageVector = doubleTapIcon,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(GyroDimens.IconInline),
                )
                Text(
                    text = doubleTapText,
                    style = GyroTypography.Badge,
                    color = GyroColors.PrimaryLight,
                    maxLines = 1,
                )
            }
        } else if (verticalTitle != null) {
            Spacer(modifier = Modifier.height(GyroDimens.Chevron))
        }
    }
}
