package dev.gyro.feature.player.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState

/**
 * Bottom sheet for picking a LAN DLNA/UPnP cast receiver, refreshing discovery,
 * disconnecting an active cast session, or falling back to system screen mirroring.
 */
@Composable
internal fun CastDevicePickerSheet(
    devices: List<CastDevice>,
    isScanning: Boolean,
    sessionState: CastSessionState,
    onSelectDevice: (CastDevice) -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSystemCastSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val activeDeviceId = when (sessionState) {
        is CastSessionState.Connected -> sessionState.device.id
        is CastSessionState.Connecting -> sessionState.device.id
        is CastSessionState.Error -> sessionState.device?.id
        CastSessionState.Disconnected -> null
    }

    GyroBottomSheet(
        title = stringResource(R.string.cast_sheet_title),
        subtitle = if (isScanning) stringResource(R.string.cast_scanning_hint) else null,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CastScanHeaderRow(
                isScanning = isScanning,
                onRefresh = onRefresh,
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
            )

            if (devices.isEmpty()) {
                CastEmptyDevicesCard(isScanning = isScanning)
            } else {
                GyroSettingsGroup {
                    devices.forEachIndexed { index, device ->
                        if (index > 0) GyroGroupDivider()
                        CastDeviceRow(
                            device = device,
                            isSelected = device.id == activeDeviceId,
                            onClick = {
                                onSelectDevice(device)
                                onDismiss()
                            },
                        )
                    }
                }
            }

            GyroSettingsGroup {
                GyroNavigationRow(
                    title = stringResource(R.string.cast_system_mirror_title),
                    subtitle = stringResource(R.string.cast_system_mirror_subtitle),
                    icon = GyroIcons.Cast,
                    onClick = {
                        onDismiss()
                        onOpenSystemCastSettings()
                    },
                )
                if (sessionState !is CastSessionState.Disconnected) {
                    GyroGroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDisconnect()
                                onDismiss()
                            }
                            .padding(horizontal = GyroDimens.ContentInset, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = GyroIcons.Close,
                            contentDescription = null,
                            tint = GyroColors.Error,
                            modifier = Modifier.size(GyroDimens.IconLeading),
                        )
                        Spacer(modifier = Modifier.width(GyroDimens.IconGap))
                        Text(
                            text = stringResource(R.string.cast_action_disconnect),
                            style = GyroTypography.RowTitle,
                            color = GyroColors.Error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CastScanHeaderRow(
    isScanning: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isScanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = GyroColors.PrimaryLight,
                )
            }
            Text(
                text = if (isScanning) {
                    stringResource(R.string.cast_scanning_hint)
                } else {
                    stringResource(R.string.cast_sheet_title)
                },
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            onClick = onRefresh,
            shape = RoundedCornerShape(999.dp),
            color = GyroColors.PanelCard,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Refresh,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.cast_action_refresh),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.PrimaryLight,
                )
            }
        }
    }
}

@Composable
private fun CastEmptyDevicesCard(isScanning: Boolean) {
    GyroSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (isScanning) {
                    stringResource(R.string.cast_scanning_hint)
                } else {
                    stringResource(R.string.cast_empty_title)
                },
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
            )
            if (!isScanning) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.cast_empty_subtitle),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun CastDeviceRow(
    device: CastDevice,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val detail = listOfNotNull(
        device.modelName.takeIf { it.isNotBlank() },
        device.host.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = GyroIcons.Cast,
            contentDescription = null,
            tint = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            modifier = Modifier.size(GyroDimens.IconLeading),
        )
        Spacer(modifier = Modifier.width(GyroDimens.IconGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.name,
                style = GyroTypography.RowTitle.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isSelected) {
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = GyroColors.Primary.copy(alpha = 0.22f),
            ) {
                Text(
                    text = stringResource(R.string.cast_device_connected_badge),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.PrimaryLight,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}
