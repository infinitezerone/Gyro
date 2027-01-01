package dev.gyro.feature.player.component

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.feature.player.PortraitSheetMetrics
import dev.gyro.feature.player.component.sheet.AnchoredSheetScaffold
import dev.gyro.feature.player.component.sheet.common.SheetToolHeader

/**
 * In-player DLNA / UPnP cast device picker sheet: reuses [AnchoredSheetScaffold] and [SheetToolHeader],
 * docked bottom half-screen in portrait and anchored to the right in landscape, keeping the in-player neutral black/white/gray theme.
 */
@Composable
internal fun CastDevicePickerSheet(
    devices: List<CastDevice>,
    isScanning: Boolean,
    sessionState: CastSessionState,
    isLandscape: Boolean,
    onSelectDevice: (CastDevice) -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSystemCastSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onBindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onUnbindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onSheetMotionActiveChanged: (Boolean) -> Unit = {},
    onHidden: () -> Unit = {},
) {
    val activeDeviceId = when (sessionState) {
        is CastSessionState.Connected -> sessionState.device.id
        is CastSessionState.Connecting -> sessionState.device.id
        is CastSessionState.Error -> sessionState.device?.id
        CastSessionState.Disconnected -> null
    }
    val connectingDeviceId = (sessionState as? CastSessionState.Connecting)?.device?.id
    val connectedDeviceId = (sessionState as? CastSessionState.Connected)?.device?.id

    BackHandler(enabled = visible, onBack = onDismiss)

    AnchoredSheetScaffold(
        visible = visible,
        isLandscape = isLandscape,
        heightFraction = 0.56f,
        onBindSheetMetricsProvider = onBindSheetMetricsProvider,
        onUnbindSheetMetricsProvider = onUnbindSheetMetricsProvider,
        onSheetMotionActiveChanged = onSheetMotionActiveChanged,
        onDismiss = onDismiss,
        onHidden = onHidden,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(),
        ) {
            SheetToolHeader(
                title = stringResource(R.string.cast_sheet_title),
                actionLabel = if (!isScanning) stringResource(R.string.cast_action_refresh) else null,
                onActionClick = if (!isScanning) onRefresh else null,
            )

            Spacer(modifier = Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
            ) {
                if (devices.isEmpty()) {
                    CastEmptyDevicesCard(isScanning = isScanning)
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isScanning) {
                            CastScanningRow(
                                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset + 4.dp),
                            )
                        }
                        GyroSettingsGroup {
                            devices.forEachIndexed { index, device ->
                                if (index > 0) {
                                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                }
                                CastDeviceRow(
                                    device = device,
                                    isSelected = device.id == activeDeviceId,
                                    isConnecting = device.id == connectingDeviceId,
                                    isConnected = device.id == connectedDeviceId,
                                    onClick = {
                                        onSelectDevice(device)
                                        onDismiss()
                                    },
                                )
                            }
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
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = GyroDimens.RowMinHeight)
                                .clickable {
                                    onDisconnect()
                                    onDismiss()
                                }
                                .padding(horizontal = GyroDimens.ContentInset),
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
}

@Composable
private fun CastScanningRow(
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = GyroColors.TextSecondary,
        )
        Text(
            text = stringResource(R.string.cast_scanning_hint),
            style = GyroTypography.Subtitle,
            color = GyroColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CastEmptyDevicesCard(isScanning: Boolean) {
    GyroSettingsGroup {
        if (isScanning) {
            CastScanningRow(
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset, vertical = 18.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.cast_empty_title),
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                )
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
    isConnecting: Boolean,
    isConnected: Boolean,
    onClick: () -> Unit,
) {
    val detail = listOfNotNull(
        device.modelName.takeIf { it.isNotBlank() },
        device.host.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = GyroDimens.RowMinHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = GyroIcons.Cast,
            contentDescription = null,
            tint = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            modifier = Modifier.size(GyroDimens.IconLeading),
        )
        Spacer(modifier = Modifier.width(GyroDimens.IconGap))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = device.name,
                style = GyroTypography.RowTitle,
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
        if (isConnecting) {
            Spacer(modifier = Modifier.width(8.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = GyroColors.PrimaryLight,
            )
        } else if (isConnected) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.cast_device_connected_badge),
                style = GyroTypography.Badge,
                color = GyroColors.PrimaryLight,
                maxLines = 1,
                modifier = Modifier
                    .clip(GyroShapes.Badge)
                    .background(GyroColors.Primary.copy(alpha = 0.16f))
                    .padding(
                        horizontal = GyroDimens.BadgePaddingHorizontal,
                        vertical = GyroDimens.BadgePaddingVertical,
                    ),
            )
        }
    }
}
