package dev.gyro.core.network.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.CastDevice
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Discovers DLNA/UPnP MediaRenderer devices on the local network via multi-interface SSDP
 * M-SEARCH (explicitly bound to active Wi-Fi/Ethernet interfaces to bypass VPN TUN routes)
 * plus passive SSDP NOTIFY listening, resolving device XMLs incrementally as a reactive [Flow].
 */
@Singleton
class DlnaDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
    @BaseHttpClient private val okHttpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val httpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    fun discoverDevices(timeoutMs: Long = DEFAULT_DISCOVER_TIMEOUT_MS): Flow<List<CastDevice>> =
        callbackFlow {
            if (!hasLocalNetworkInterface()) {
                Log.i(TAG, "No active LAN/Wi-Fi interface detected; skipping DLNA discovery")
                close()
                return@callbackFlow
            }

            val multicastLock = createMulticastLock()
            runCatching { multicastLock?.acquire() }

            val stateMutex = Mutex()
            val devices = linkedMapOf<String, CastDevice>()
            val seenLocations = ConcurrentHashMap.newKeySet<String>()
            val fetchJobs = ConcurrentHashMap.newKeySet<Job>()
            val sockets = openSearchSockets()

            if (sockets.isEmpty()) {
                runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
                close()
                return@callbackFlow
            }

            val searchJob = launch(ioDispatcher) {
                try {
                    val onLocation: (String) -> Unit = { location ->
                        handleDiscoveredLocation(
                            location = location,
                            seenLocations = seenLocations,
                            fetchJobs = fetchJobs,
                            scope = this,
                        ) { device ->
                            val snapshot = stateMutex.withLock {
                                devices[device.id] = device
                                devices.values.sortedBy { it.name.lowercase(Locale.US) }
                            }
                            trySend(snapshot)
                        }
                    }
                    val listeners = sockets.map { socket ->
                        launch(ioDispatcher) { receiveResponses(socket, timeoutMs, onLocation) }
                    }
                    sendSearchBursts(sockets)
                    listeners.joinAll()
                    fetchJobs.toList().joinAll()
                } finally {
                    sockets.forEach { sock -> runCatching { sock.close() } }
                    runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
                    close()
                }
            }

            awaitClose {
                searchJob.cancel()
                sockets.forEach { sock -> runCatching { sock.close() } }
                runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
            }
        }.flowOn(ioDispatcher)

    private fun handleDiscoveredLocation(
        location: String,
        seenLocations: MutableSet<String>,
        fetchJobs: MutableSet<Job>,
        scope: CoroutineScope,
        onDeviceResolved: suspend (CastDevice) -> Unit,
    ) {
        if (!seenLocations.add(location)) return
        val job = scope.launch(ioDispatcher) {
            val device = fetchDeviceDescription(location) ?: return@launch
            onDeviceResolved(device)
        }
        fetchJobs += job
        job.invokeOnCompletion { fetchJobs -= job }
    }

    private fun openSearchSockets(): List<DatagramSocket> {
        val sockets = mutableListOf<DatagramSocket>()
        val lanInterfaces = resolveLanInterfaces()
        for (ni in lanInterfaces) {
            runCatching {
                MulticastSocket().apply {
                    soTimeout = SOCKET_POLL_TIMEOUT_MS
                    timeToLive = SSDP_TTL
                    networkInterface = ni
                }
            }.getOrNull()?.let { sockets += it }
        }
        if (sockets.isEmpty()) {
            runCatching { DatagramSocket().apply { soTimeout = SOCKET_POLL_TIMEOUT_MS } }
                .getOrNull()?.let { sockets += it }
        }
        // Best-effort passive NOTIFY listener on port 1900 for devices that broadcast advertisements.
        val primaryNi = lanInterfaces.firstOrNull()
        val multicastGroup = runCatching { InetAddress.getByName(SSDP_MULTICAST_ADDR) }.getOrNull()
        if (multicastGroup != null) {
            runCatching {
                MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(SSDP_PORT))
                    soTimeout = SOCKET_POLL_TIMEOUT_MS
                    if (primaryNi != null) {
                        joinGroup(InetSocketAddress(multicastGroup, SSDP_PORT), primaryNi)
                    } else {
                        @Suppress("DEPRECATION")
                        joinGroup(multicastGroup)
                    }
                }
            }.getOrNull()?.let { sockets += it }
        }
        return sockets
    }

    private fun resolveLanInterfaces(): List<NetworkInterface> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeLanIps = cm?.activeNetwork?.let { network ->
            val caps = cm.getNetworkCapabilities(network)
            val isLan = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (isLan) cm.getLinkProperties(network)?.linkAddresses else null
        }.orEmpty()
            .mapNotNull { it.address as? Inet4Address }
            .mapNotNull { it.hostAddress }
            .toSet()

        val all = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
        val candidates = all.filter { ni ->
            val name = ni.name.lowercase(Locale.US)
            val isVirtualTunnel = name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("tap")
            ni.isUp && !ni.isLoopback && ni.supportsMulticast() && !isVirtualTunnel &&
                ni.inetAddresses.asSequence().any { it is Inet4Address && !it.isLoopbackAddress }
        }
        if (activeLanIps.isEmpty()) return candidates
        val preferred = candidates.filter { ni ->
            ni.inetAddresses.asSequence().any { (it as? Inet4Address)?.hostAddress in activeLanIps }
        }
        return preferred.ifEmpty { candidates }
    }

    private suspend fun sendSearchBursts(sockets: List<DatagramSocket>) {
        val group = runCatching { InetAddress.getByName(SSDP_MULTICAST_ADDR) }.getOrNull() ?: return
        val targets = listOf(
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "urn:schemas-upnp-org:service:AVTransport:1",
            "ssdp:all",
        )
        repeat(2) { burst ->
            if (burst > 0) delay(SECOND_BURST_DELAY_MS)
            for (sock in sockets) {
                for (st in targets) {
                    val payload = buildMSearchPacket(st)
                    runCatching {
                        sock.send(DatagramPacket(payload, payload.size, group, SSDP_PORT))
                    }
                }
            }
        }
    }

    private fun receiveResponses(
        socket: DatagramSocket,
        timeoutMs: Long,
        onLocationFound: (String) -> Unit,
    ) {
        val buf = ByteArray(8192)
        val packet = DatagramPacket(buf, buf.size)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !socket.isClosed) {
            try {
                socket.receive(packet)
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val location = DlnaXmlParser.parseSsdpLocation(text) ?: continue
                onLocationFound(location)
            } catch (_: SocketTimeoutException) {
                // Poll until overall timeout deadline expires.
            } catch (_: IOException) {
                break
            }
        }
    }

    private fun fetchDeviceDescription(locationUrl: String): CastDevice? {
        val request = Request.Builder().url(locationUrl).get().build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val xml = response.body?.string().orEmpty()
                if (xml.isBlank()) return null
                DlnaXmlParser.parseDeviceDescription(xml, locationUrl)
            }
        } catch (t: IOException) {
            Log.w(TAG, "Failed to fetch DLNA description at $locationUrl: ${t.message}")
            null
        }
    }

    private fun hasLocalNetworkInterface(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (caps != null) {
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty().any { ni ->
                ni.isUp && !ni.isLoopback && ni.inetAddresses.asSequence().any { addr ->
                    addr is Inet4Address && addr.isSiteLocalAddress
                }
            }
        }.getOrDefault(true)
    }

    private fun createMulticastLock(): WifiManager.MulticastLock? {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return wifi?.createMulticastLock("gyro-dlna-discovery")?.apply {
            setReferenceCounted(false)
        }
    }

    private companion object {
        private const val TAG = "Gyro/DlnaDiscovery"
        private const val SSDP_MULTICAST_ADDR = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val SSDP_TTL = 4
        private const val SOCKET_POLL_TIMEOUT_MS = 600
        private const val SECOND_BURST_DELAY_MS = 450L
        const val DEFAULT_DISCOVER_TIMEOUT_MS = 5_000L

        private fun buildMSearchPacket(searchTarget: String): ByteArray = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: $SSDP_MULTICAST_ADDR:$SSDP_PORT\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 3\r\n" +
                "ST: $searchTarget\r\n" +
                "USER-AGENT: Gyro/1.0 UPnP/1.1\r\n\r\n"
            ).toByteArray(Charsets.US_ASCII)
    }
}
