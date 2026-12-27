package dev.gyro.core.data.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * [ConnectivityManager]-backed [NetworkMonitor].
 *
 * Tracks the active set of internet-capable networks (matching Now in Android / minibgm) so
 * brief handovers such as Wi-Fi <-> cellular never emit spurious offline flickers.
 */
@Singleton
class ConnectivityManagerNetworkMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : NetworkMonitor {

    private val connectivityManager: ConnectivityManager?
        get() = context.getSystemService(ConnectivityManager::class.java)

    override val networkState: Flow<NetworkState> =
        callbackFlow {
            val cm = connectivityManager
            if (cm == null) {
                channel.trySend(NetworkState(isOnline = false, isMetered = false, isLanAvailable = false))
                channel.close()
                return@callbackFlow
            }

            val callback = object : ConnectivityManager.NetworkCallback() {
                private val networks = mutableSetOf<Network>()

                override fun onAvailable(network: Network) {
                    networks += network
                    channel.trySend(cm.readState(isOnlineOverride = true))
                }

                override fun onLost(network: Network) {
                    networks -= network
                    channel.trySend(cm.readState(isOnlineOverride = networks.isNotEmpty()))
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    channel.trySend(
                        cm.readState(
                            isOnlineOverride = networks.isNotEmpty() || cm.isCurrentlyConnected(),
                        ),
                    )
                }
            }

            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val registered = runCatching {
                cm.registerNetworkCallback(request, callback)
            }.isSuccess

            channel.trySend(cm.readState())

            awaitClose {
                if (registered) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
            .flowOn(ioDispatcher)
            .distinctUntilChanged()
            .conflate()

    override val isOnline: Flow<Boolean> =
        networkState.map { it.isOnline }.distinctUntilChanged()

    override val isMetered: Flow<Boolean> =
        networkState.map { it.isMetered }.distinctUntilChanged()

    override val isLanAvailable: Flow<Boolean> =
        networkState.map { it.isLanAvailable }.distinctUntilChanged()

    override fun currentState(): NetworkState =
        connectivityManager?.readState() ?: NetworkState(
            isOnline = false,
            isMetered = false,
            isLanAvailable = false,
        )

    private fun ConnectivityManager.readState(isOnlineOverride: Boolean? = null): NetworkState {
        val online = isOnlineOverride ?: isCurrentlyConnected()
        val caps = activeNetwork?.let(::getNetworkCapabilities)
        val lanAvailable = if (caps == null) {
            online
        } else {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        return NetworkState(
            isOnline = online,
            isMetered = isActiveNetworkMetered,
            isLanAvailable = lanAvailable,
        )
    }

    private fun ConnectivityManager.isCurrentlyConnected(): Boolean =
        activeNetwork
            ?.let(::getNetworkCapabilities)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: false
}
