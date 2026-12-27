package dev.gyro.feature.downloads

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.UserSettings

private val CONCURRENCY_OPTIONS =
    (UserSettings.MIN_DOWNLOAD_CONCURRENT_TASKS..UserSettings.MAX_DOWNLOAD_CONCURRENT_TASKS).toList()

/** Speed limit choices in KB/s (0 = unlimited). */
private val SPEED_LIMIT_OPTIONS_KBPS = listOf(
    0,
    1 * 1024,
    2 * 1024,
    5 * 1024,
    10 * 1024,
)

@Composable
internal fun DownloadSettingsSheet(
    wifiOnly: Boolean,
    maxConcurrentTasks: Int,
    speedLimitKbps: Int,
    isMeteredNetwork: Boolean,
    availableBytes: Long,
    onWifiOnlyChange: (Boolean) -> Unit,
    onMaxConcurrentChange: (Int) -> Unit,
    onSpeedLimitChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var showConcurrencyPicker by remember { mutableStateOf(false) }
    var showSpeedPicker by remember { mutableStateOf(false) }

    val speedLabel = if (speedLimitKbps <= 0) {
        stringResource(R.string.downloads_settings_speed_unlimited)
    } else {
        stringResource(R.string.downloads_settings_speed_mbps_fmt, speedLimitKbps / 1024)
    }

    GyroBottomSheet(
        title = stringResource(R.string.downloads_settings_title),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            GyroSettingsGroup {
                GyroSwitchRow(
                    title = stringResource(R.string.downloads_settings_wifi_only),
                    subtitle = if (wifiOnly && isMeteredNetwork) {
                        stringResource(R.string.downloads_settings_wifi_only_metered_hint)
                    } else {
                        stringResource(R.string.downloads_settings_wifi_only_desc)
                    },
                    icon = GyroIcons.Cloud,
                    checked = wifiOnly,
                    onCheckedChange = onWifiOnlyChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroNavigationRow(
                    title = stringResource(R.string.downloads_settings_concurrency),
                    icon = GyroIcons.Download,
                    value = stringResource(R.string.downloads_settings_concurrency_fmt, maxConcurrentTasks),
                    onClick = { showConcurrencyPicker = true },
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroNavigationRow(
                    title = stringResource(R.string.downloads_settings_speed_limit),
                    icon = GyroIcons.Speed,
                    value = speedLabel,
                    onClick = { showSpeedPicker = true },
                )
                if (availableBytes > 0L) {
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroNavigationRow(
                        title = stringResource(R.string.downloads_settings_storage_label),
                        icon = GyroIcons.Folder,
                        value = Formatter.formatShortFileSize(context, availableBytes),
                        showChevron = false,
                        onClick = {},
                    )
                }
            }
        }
    }

    if (showConcurrencyPicker) {
        val options = CONCURRENCY_OPTIONS.map { count ->
            GyroOptionItem(
                title = stringResource(R.string.downloads_settings_concurrency_fmt, count),
                selected = count == maxConcurrentTasks,
            )
        }
        GyroOptionBottomSheet(
            title = stringResource(R.string.downloads_settings_concurrency),
            options = options,
            onSelect = { index ->
                onMaxConcurrentChange(CONCURRENCY_OPTIONS[index])
                showConcurrencyPicker = false
            },
            onDismiss = { showConcurrencyPicker = false },
        )
    }

    if (showSpeedPicker) {
        val options = SPEED_LIMIT_OPTIONS_KBPS.map { kbps ->
            val label = if (kbps <= 0) {
                stringResource(R.string.downloads_settings_speed_unlimited)
            } else {
                stringResource(R.string.downloads_settings_speed_mbps_fmt, kbps / 1024)
            }
            GyroOptionItem(
                title = label,
                selected = kbps == speedLimitKbps,
            )
        }
        GyroOptionBottomSheet(
            title = stringResource(R.string.downloads_settings_speed_limit),
            options = options,
            onSelect = { index ->
                onSpeedLimitChange(SPEED_LIMIT_OPTIONS_KBPS[index])
                showSpeedPicker = false
            },
            onDismiss = { showSpeedPicker = false },
        )
    }
}
