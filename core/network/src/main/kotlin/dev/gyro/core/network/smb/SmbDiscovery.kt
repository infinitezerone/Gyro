package dev.gyro.core.network.smb

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSourceType
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 局域网 mDNS（`_smb._tcp.` / `_webdav._tcp.` / `_webdavs._tcp.`）与 WS-Discovery 主机自动发现。
 *
 * 群晖、威联通、飞牛、macOS 与开启 Avahi 的 Linux 会自动广播 mDNS；
 * 开启网络发现与共享的 Windows 主机通过 WS-Discovery (UDP 3702) 探测。
 */
@Singleton
class SmbDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val resolveMutex = Mutex()

    /**
     * 在 [timeoutMs] 内以 [Flow] 形式持续监听并实时发射最新发现的局域网主机列表。
     * 每解析成功一台设备即刻发射，UI 可实时展示发现进度，无需死等超时。
     */
    fun discoverHosts(timeoutMs: Long = DEFAULT_DISCOVER_TIMEOUT_MS): Flow<List<DiscoveredSmbHost>> =
        callbackFlow {
            if (!hasLocalNetworkInterface()) {
                Log.i(TAG, "No active LAN/Wi-Fi interface detected; skipping LAN discovery")
                close()
                return@callbackFlow
            }
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            if (nsdManager == null) {
                close()
                return@callbackFlow
            }

            val multicastLock = createMulticastLock()
            val stateMutex = Mutex()
            val resolved = mutableListOf<DiscoveredSmbHost>()
            val seenKeys = ConcurrentHashMap.newKeySet<String>()
            val resolveJobs = ConcurrentHashMap.newKeySet<Job>()
            val activeListeners = ConcurrentHashMap.newKeySet<NsdManager.DiscoveryListener>()

            suspend fun addHost(host: DiscoveredSmbHost) {
                val snapshot = stateMutex.withLock {
                    val index = resolved.indexOfFirst {
                        it.type == host.type && it.host == host.host && it.port == host.port
                    }
                    if (index >= 0) {
                        // 若已有项名字是 IP 地址，而新项有具体主机名，优先用更具体的主机名
                        if (resolved[index].name == resolved[index].host && host.name != host.host) {
                            resolved[index] = host
                        }
                    } else {
                        resolved += host
                    }
                    deduplicateHosts(resolved.toList())
                }
                trySend(snapshot)
            }

            fun startNsdDiscovery(
                serviceType: String,
                sourceType: RemoteSourceType,
                useTls: Boolean,
                defaultPort: Int,
            ): Boolean {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String) {
                        Log.i(TAG, "NSD discovery started: regType=$regType")
                    }

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        val name = serviceInfo.serviceName.orEmpty()
                        val dedupKey = "$serviceType|$name"
                        Log.i(TAG, "onServiceFound: '$name', type='${serviceInfo.serviceType}'")
                        if (name.isEmpty() || !seenKeys.add(dedupKey)) return
                        val sanitized = sanitizeServiceInfo(serviceInfo)
                        val job = launch(ioDispatcher) {
                            val host = resolveService(
                                nsdManager = nsdManager,
                                serviceInfo = sanitized,
                                sourceType = sourceType,
                                useTls = useTls,
                                defaultPort = defaultPort,
                            )
                            Log.i(TAG, "Resolution outcome for '$name': $host")
                            if (host != null) {
                                addHost(host)
                            }
                        }
                        resolveJobs += job
                        job.invokeOnCompletion { resolveJobs -= job }
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                    override fun onDiscoveryStopped(serviceType: String) = Unit

                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        Log.w(TAG, "NSD startDiscovery failed ($serviceType): errorCode=$errorCode")
                    }

                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                        Log.w(TAG, "NSD stopDiscovery failed ($serviceType): errorCode=$errorCode")
                    }
                }
                return runCatching {
                    nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                    activeListeners += listener
                    true
                }.onFailure { t ->
                    Log.w(TAG, "NSD discovery failed for $serviceType: ${t.message}")
                }.getOrDefault(false)
            }

            // 并发启动 WS-Discovery 探测（探测开启了网络发现与共享的 Windows 电脑）
            val wsdJob = launch(ioDispatcher) {
                probeWsDiscovery { host ->
                    Log.i(TAG, "WS-Discovery discovered host: $host")
                    launch { addHost(host) }
                }
            }

            runCatching { multicastLock?.acquire() }
            val startedAnyNsd = listOf(
                startNsdDiscovery(SERVICE_TYPE, RemoteSourceType.SMB, useTls = false, defaultPort = DEFAULT_SMB_PORT),
                startNsdDiscovery(WEBDAV_SERVICE_TYPE, RemoteSourceType.WEBDAV, useTls = false, defaultPort = DEFAULT_WEBDAV_PORT),
                startNsdDiscovery(WEBDAVS_SERVICE_TYPE, RemoteSourceType.WEBDAV, useTls = true, defaultPort = DEFAULT_WEBDAVS_PORT),
            ).any { it }

            if (!startedAnyNsd) {
                Log.w(TAG, "No NSD service type could be started; continuing with WS-Discovery only")
            }

            val timerJob = launch {
                delay(timeoutMs)
                withTimeoutOrNull(RESOLVE_DRAIN_MS) {
                    resolveJobs.toList().joinAll()
                }
                close()
            }

            awaitClose {
                timerJob.cancel()
                wsdJob.cancel()
                activeListeners.forEach { listener ->
                    runCatching { nsdManager.stopServiceDiscovery(listener) }
                }
                resolveJobs.forEach { it.cancel() }
                runCatching { multicastLock?.release() }
            }
        }.flowOn(ioDispatcher)

    /** 一次性挂起扫描（保留向后兼容），在 [timeoutMs] 后返回最终收集到的主机列表。 */
    suspend fun discover(timeoutMs: Long = DEFAULT_DISCOVER_TIMEOUT_MS): List<DiscoveredSmbHost> =
        withContext(ioDispatcher) {
            discoverHosts(timeoutMs).lastOrNull() ?: emptyList()
        }

    // Android 14+ (API 34) registerServiceInfoCallback 在系统服务遇到空 TXT 记录（如 macOS SMB）时
    // 会内部抛出异常并静默丢弃回调，因此统一使用稳定的 resolveService 解析。
    @Suppress("DEPRECATION")
    private suspend fun resolveService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        sourceType: RemoteSourceType,
        useTls: Boolean,
        defaultPort: Int,
    ): DiscoveredSmbHost? = resolveMutex.withLock {
        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val resumed = AtomicBoolean(false)
                val resolveListener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "NSD resolve failed: '${info.serviceName}', code=$errorCode")
                        val fallback = resolveDirectByName(info, sourceType, useTls, defaultPort)
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(fallback)
                        }
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        Log.i(TAG, "NSD onServiceResolved: '${info.serviceName}', host=${info.host}, port=${info.port}")
                        val rawAddr = info.host?.takeIf { !it.isLoopbackAddress }
                        // macOS 注册 mDNS 时常用 IPv6 link-local 作为首选主机，若为 IPv6 尝试通过主机名解析其 IPv4 地址
                        val bestAddr = if (rawAddr != null && (rawAddr !is Inet4Address || rawAddr.isLinkLocalAddress)) {
                            val hostName = rawAddr.hostName.takeIf { !it.isNullOrBlank() && it != rawAddr.hostAddress }
                                ?: "${info.serviceName}.local"
                            resolveIpv4ByName(hostName) ?: rawAddr
                        } else {
                            rawAddr
                        }
                        val host = bestAddr?.hostAddress
                        val result = if (host != null) {
                            DiscoveredSmbHost(
                                name = info.serviceName.orEmpty().ifBlank { host },
                                host = host,
                                port = if (info.port > 0) info.port else defaultPort,
                                type = sourceType,
                                useTls = useTls,
                            )
                        } else {
                            resolveDirectByName(info, sourceType, useTls, defaultPort)
                        }
                        Log.i(TAG, "NSD resolved final result: $result")
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(result)
                        }
                    }
                }
                runCatching {
                    nsdManager.resolveService(serviceInfo, resolveListener)
                }.onFailure { t ->
                    Log.w(TAG, "nsdManager.resolveService threw: ${t.message}")
                    if (resumed.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(null)
                    }
                }
            }
        }
    }

    private fun resolveDirectByName(
        serviceInfo: NsdServiceInfo,
        sourceType: RemoteSourceType = RemoteSourceType.SMB,
        useTls: Boolean = false,
        defaultPort: Int = DEFAULT_SMB_PORT,
    ): DiscoveredSmbHost? {
        val name = serviceInfo.serviceName.orEmpty()
        if (name.isBlank()) return null
        val hostName = if (name.endsWith(".local")) name else "$name.local"
        val host = resolveIpv4ByName(hostName)?.hostAddress ?: return null
        return DiscoveredSmbHost(
            name = name,
            host = host,
            port = if (serviceInfo.port > 0) serviceInfo.port else defaultPort,
            type = sourceType,
            useTls = useTls,
        )
    }

    private fun resolveIpv4ByName(hostName: String): InetAddress? = runCatching {
        InetAddress.getAllByName(hostName).firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
    }.getOrNull()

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
        return wifi?.createMulticastLock("gyro-smb-discovery")?.apply {
            setReferenceCounted(false)
        }
    }

    private fun probeWsDiscovery(onHostDiscovered: (DiscoveredSmbHost) -> Unit) {
        val socket = runCatching { DatagramSocket() }.getOrNull() ?: return
        socket.use { sock ->
            sock.broadcast = true
            sock.soTimeout = 1_000

            val wildcardProbe = buildProbeEnvelope(typesBody = "<wsd:Probe/>")
            val computerProbe = buildProbeEnvelope(
                extraNamespace = """xmlns:pub="http://schemas.microsoft.com/windows/pub/2005/07"""",
                typesBody = "<wsd:Probe><wsd:Types>pub:Computer</wsd:Types></wsd:Probe>",
            )

            val targets = buildSet {
                runCatching { add(InetAddress.getByName(WS_DISCOVERY_MULTICAST_IP)) }
                runCatching { add(InetAddress.getByName("255.255.255.255")) }
                runCatching {
                    NetworkInterface.getNetworkInterfaces()?.asSequence()?.forEach { iface ->
                        if (iface.isUp && !iface.isLoopback) {
                            iface.interfaceAddresses.mapNotNull { it.broadcast }.forEach(::add)
                        }
                    }
                }
            }

            for (target in targets) {
                runCatching {
                    sock.send(DatagramPacket(wildcardProbe, wildcardProbe.size, target, WS_DISCOVERY_PORT))
                    sock.send(DatagramPacket(computerProbe, computerProbe.size, target, WS_DISCOVERY_PORT))
                }
            }

            val buf = ByteArray(8192)
            val packet = DatagramPacket(buf, buf.size)
            val deadline = System.currentTimeMillis() + WS_DISCOVERY_TIMEOUT_MS

            while (System.currentTimeMillis() < deadline) {
                try {
                    sock.receive(packet)
                    val ip = packet.address?.hostAddress ?: continue
                    val xml = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    if (!xml.contains("ProbeMatches", ignoreCase = true)) continue

                    val name = parseWsDiscoveryName(xml)
                        ?: packet.address?.hostName?.takeIf { !it.isNullOrBlank() && it != ip }
                        ?: ip

                    onHostDiscovered(DiscoveredSmbHost(name = name, host = ip, port = DEFAULT_SMB_PORT))
                } catch (_: SocketTimeoutException) {
                    // Loop around until deadline
                } catch (_: Throwable) {
                    break
                }
            }
        }
    }

    private fun buildProbeEnvelope(
        extraNamespace: String = "",
        typesBody: String,
    ): ByteArray {
        val messageId = UUID.randomUUID().toString()
        val nsSuffix = if (extraNamespace.isNotBlank()) "\n               $extraNamespace" else ""
        return """<?xml version="1.0" encoding="utf-8"?>
<soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope"
               xmlns:wsa="http://schemas.xmlsoap.org/ws/2004/08/addressing"
               xmlns:wsd="http://schemas.xmlsoap.org/ws/2005/04/discovery"$nsSuffix>
  <soap:Header>
    <wsa:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</wsa:To>
    <wsa:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</wsa:Action>
    <wsa:MessageID>urn:uuid:$messageId</wsa:MessageID>
  </soap:Header>
  <soap:Body>
    $typesBody
  </soap:Body>
</soap:Envelope>""".trimIndent().toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val TAG = "Gyro/SmbDiscovery"
        private const val SERVICE_TYPE = "_smb._tcp."
        private const val WEBDAV_SERVICE_TYPE = "_webdav._tcp."
        private const val WEBDAVS_SERVICE_TYPE = "_webdavs._tcp."
        private const val DEFAULT_SMB_PORT = 445
        private const val DEFAULT_WEBDAV_PORT = 80
        private const val DEFAULT_WEBDAVS_PORT = 443
        private const val WS_DISCOVERY_MULTICAST_IP = "239.255.255.250"
        private const val WS_DISCOVERY_PORT = 3702
        const val DEFAULT_DISCOVER_TIMEOUT_MS = 8_000L
        private const val RESOLVE_TIMEOUT_MS = 2_500L
        private const val RESOLVE_DRAIN_MS = 2_000L
        private const val WS_DISCOVERY_TIMEOUT_MS = 4_000L

        internal fun parseWsDiscoveryName(xml: String): String? {
            // 1. 匹配 Windows 在 Scopes 中发布的计算机名称：http://www.microsoft.com/windows/netbios/name/COMPUTER_NAME
            Regex("""/windows/netbios/name/([^\s<]+)""", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            // 2. 泛用 netbios 前缀
            Regex("""netbios(?:/name/|:)([^\s<]+)""", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            // 3. 匹配 ComputerName 标签
            Regex("""<[^:]*:?ComputerName>([^<]+)</""", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            return null
        }

        internal fun cleanServiceType(rawType: String?): String {
            val type = rawType.orEmpty().trim().trimStart('.')
            val withDot = if (type.endsWith(".")) type else "$type."
            return if (withDot.isNotBlank() && withDot != ".") withDot else SERVICE_TYPE
        }

        internal fun sanitizeServiceInfo(serviceInfo: NsdServiceInfo): NsdServiceInfo =
            NsdServiceInfo().apply {
                serviceName = serviceInfo.serviceName
                serviceType = cleanServiceType(serviceInfo.serviceType)
            }

        internal fun deduplicateHosts(hosts: List<DiscoveredSmbHost>): List<DiscoveredSmbHost> =
            hosts.distinctBy { Triple(it.type, it.host, it.port) }
                .sortedBy { it.name.lowercase(Locale.US) }
    }
}
