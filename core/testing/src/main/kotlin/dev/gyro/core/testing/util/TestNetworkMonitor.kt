package dev.gyro.core.testing.util

import dev.gyro.core.data.util.NetworkMonitor
import dev.gyro.core.data.util.NetworkState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class TestNetworkMonitor(
    initialState: NetworkState = NetworkState(),
) : NetworkMonitor {

    private val stateFlow = MutableStateFlow(initialState)

    override val networkState: Flow<NetworkState> = stateFlow
    override val isOnline: Flow<Boolean> = stateFlow.map { it.isOnline }.distinctUntilChanged()
    override val isMetered: Flow<Boolean> = stateFlow.map { it.isMetered }.distinctUntilChanged()
    override val isLanAvailable: Flow<Boolean> = stateFlow.map { it.isLanAvailable }.distinctUntilChanged()

    override fun currentState(): NetworkState = stateFlow.value

    fun setState(state: NetworkState) {
        stateFlow.value = state
    }

    fun setOnline(online: Boolean) {
        stateFlow.value = stateFlow.value.copy(isOnline = online)
    }

    fun setMetered(metered: Boolean) {
        stateFlow.value = stateFlow.value.copy(isMetered = metered)
    }

    fun setLanAvailable(available: Boolean) {
        stateFlow.value = stateFlow.value.copy(isLanAvailable = available)
    }
}
