package dev.gyro.core.data.util

import kotlinx.coroutines.flow.Flow

/**
 * Snapshot of the device's current network connectivity state.
 */
data class NetworkState(
    val isOnline: Boolean = true,
    val isMetered: Boolean = false,
    val isLanAvailable: Boolean = true,
)

/**
 * Global reactive network connectivity monitor (aligned with Now in Android / minibgm).
 */
interface NetworkMonitor {
    val networkState: Flow<NetworkState>
    val isOnline: Flow<Boolean>
    val isMetered: Flow<Boolean>
    val isLanAvailable: Flow<Boolean>

    /** Synchronous snapshot for hot paths such as queue claiming and policy checks. */
    fun currentState(): NetworkState
}
