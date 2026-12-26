package dev.gyro.feature.player

import dev.gyro.core.designsystem.component.platform.LocalNetworkPermissionRunner

/**
 * Runs a cast LAN action only after Android's local-network permission has been granted.
 *
 * Android 17 blocks Wi-Fi/SSDP access for apps without `ACCESS_LOCAL_NETWORK`; without this
 * gate, opening or refreshing the cast picker silently produces an empty device list.
 */
internal fun localNetworkPermissionGate(
    runner: LocalNetworkPermissionRunner,
    onDenied: () -> Unit,
): (() -> Unit) -> Unit = { action ->
    runner(
        onGranted = action,
        onDenied = onDenied,
    )
}
