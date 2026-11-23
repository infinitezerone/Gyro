package dev.gyro.core.network.smb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.DiscoveredSmbHost
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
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
 * 局域网 mDNS (`_smb._tcp.`) SMB 主机自动发现（基于系统 [NsdManager]，零额外依赖）。
 *
 * 群晖、威联通、飞牛、macOS 与开启 Avahi 的 Linux 会自动广播 `_smb._tcp.`；
 * Windows 默认不广播 mDNS，仍需手动填写 IP。
 */
@Singleton
class SmbDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val resolveMutex = Mutex()
    private val callbackExecutor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "gyro-nsd-callback").apply { isDaemon = true }
        }
    }

    /**
     * 在 [timeoutMs] 内以 [Flow] 形式持续监听并实时发射最新发现的 SMB 主机列表。
     * 每解析成功一台设备即刻发射，UI 可实时展示发现进度，无需死等超时。
     */
    fun discoverHosts(timeoutMs: Long = DEFAULT_DISCOVER_TIMEOUT_MS): Flow<List<DiscoveredSmbHost>> =
        callbackFlow {
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            if (nsdManager == null) {
                channel.close()
                return@callbackFlow
            }

            val multicastLock = createMulticastLock()
            val resolved = Collections.synchronizedList(mutableListOf<DiscoveredSmbHost>())
            val seenNames = Collections.synchronizedSet(mutableSetOf<String>())
            val resolveJobs = Collections.synchronizedList(mutableListOf<Job>())
            val discoveryActive = AtomicBoolean(false)

            fun emitCurrent() {
                trySend(deduplicateHosts(resolved.toList()))
            }

            fun addHost(host: DiscoveredSmbHost) {
                synchronized(resolved) {
                    val index = resolved.indexOfFirst { it.host == host.host && it.port == host.port }
                    if (index >= 0) {
                        // 若已有项名字是 IP 地址，而新项有具体主机名，优先用更具体的主机名
                        if (resolved[index].name == resolved[index].host && host.name != host.host) {
                            resolved[index] = host
                        }
                    } else {
                        resolved.add(host)
                    }
                }
                emitCurrent()
            }

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    Log.i(TAG, "NSD discovery started: regType=$regType")
                    discoveryActive.set(true)
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val key = serviceInfo.serviceName.orEmpty()
                    Log.i(TAG, "onServiceFound: '$key', type='${serviceInfo.serviceType}'")
                    if (key.isEmpty() || !seenNames.add(key)) return
                    val sanitized = sanitizeServiceInfo(serviceInfo)
                    resolveJobs += launch(ioDispatcher) {
                        val host = resolveService(nsdManager, sanitized)
                        Log.i(TAG, "Resolution outcome for '$key': $host")
                        if (host != null) {
                            addHost(host)
                        }
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                override fun onDiscoveryStopped(serviceType: String) {
                    discoveryActive.set(false)
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "NSD startDiscovery failed: errorCode=$errorCode")
                    discoveryActive.set(false)
                    channel.close()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "NSD stopDiscovery failed: errorCode=$errorCode")
                    discoveryActive.set(false)
                }
            }

            // 并发启动 WS-Discovery 探测（探测开启了网络发现与共享的 Windows 电脑）
            val wsdJob = launch(ioDispatcher) {
                probeWsDiscovery { host ->
                    Log.i(TAG, "WS-Discovery discovered host: $host")
                    addHost(host)
                }
            }

            try {
                runCatching { multicastLock?.acquire() }
                nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (t: Throwable) {
                Log.w(TAG, "NSD SMB discovery failed: ${t.message}")
                runCatching { multicastLock?.release() }
                channel.close(t)
                return@callbackFlow
            }

            val timerJob = launch {
                delay(timeoutMs)
                withTimeoutOrNull(RESOLVE_DRAIN_MS) {
                    resolveJobs.toList().joinAll()
                }
                channel.close()
            }

            awaitClose {
                timerJob.cancel()
                wsdJob.cancel()
                if (discoveryActive.get()) {
                    runCatching { nsdManager.stopServiceDiscovery(listener) }
                }
                resolveJobs.toList().forEach { it.cancel() }
                runCatching { multicastLock?.release() }
            }
        }.flowOn(ioDispatcher)

    /** 一次性挂起扫描（保留向后兼容），在 [timeoutMs] 后返回最终收集到的主机列表。 */
    suspend fun discover(timeoutMs: Long = DEFAULT_DISCOVER_TIMEOUT_MS): List<DiscoveredSmbHost> =
        withContext(ioDispatcher) {
            discoverHosts(timeoutMs).lastOrNull() ?: emptyList()
        }

    private suspend fun resolveService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): DiscoveredSmbHost? {
        // 注：Android 14+ (API 34) 引入的 registerServiceInfoCallback 在系统服务遇到空 TXT 记录（如 macOS SMB）时
        // 会在系统服务内部抛出 IllegalArgumentException: Key cannot be empty 并静默丢弃回调，
        // 因此使用稳定的 resolveLegacy 进行解析。
        return resolveLegacy(nsdManager, serviceInfo)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun resolveApi34(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): DiscoveredSmbHost? {
        val callbackRef = AtomicReference<NsdManager.ServiceInfoCallback?>()
        val fallbackRef = AtomicReference<DiscoveredSmbHost?>()
        val result = try {
            withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val resumed = AtomicBoolean(false)
                    val callback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            if (resumed.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(resolveDirectByName(serviceInfo))
                            }
                        }

                        override fun onServiceUpdated(updated: NsdServiceInfo) {
                            val addr = pickBestAddress(updated.hostAddresses, updated.serviceName) ?: return
                            val host = addr.hostAddress ?: return
                            val isIdealIpv4 = addr is Inet4Address
                            val hostResult = DiscoveredSmbHost(
                                name = updated.serviceName.orEmpty().ifBlank { host },
                                host = host,
                                port = if (updated.port > 0) updated.port else DEFAULT_SMB_PORT,
                            )
                            fallbackRef.set(hostResult)
                            // 优先锁定 IPv4；若是 link-local IPv6 则先存为候选，等待是否接收到后续 IPv4 更新
                            if (isIdealIpv4 || !addr.isLinkLocalAddress) {
                                if (resumed.compareAndSet(false, true) && cont.isActive) {
                                    cont.resume(hostResult)
                                }
                            }
                        }

                        override fun onServiceLost() = Unit

                        override fun onServiceInfoCallbackUnregistered() = Unit
                    }
                    callbackRef.set(callback)
                    nsdManager.registerServiceInfoCallback(serviceInfo, callbackExecutor, callback)
                }
            }
        } finally {
            callbackRef.get()?.let { cb ->
                runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
            }
        }
        return result ?: fallbackRef.get() ?: resolveDirectByName(serviceInfo)
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveLegacy(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): DiscoveredSmbHost? = resolveMutex.withLock {
        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val resumed = AtomicBoolean(false)
                val resolveListener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "Legacy resolve failed: '${info.serviceName}', code=$errorCode")
                        val fallback = resolveDirectByName(info)
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(fallback)
                        }
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        Log.i(TAG, "Legacy onServiceResolved: '${info.serviceName}', host=${info.host}, port=${info.port}")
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
                                port = if (info.port > 0) info.port else DEFAULT_SMB_PORT,
                            )
                        } else {
                            resolveDirectByName(info)
                        }
                        Log.i(TAG, "Legacy resolved final result: $result")
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(result)
                        }
                    }
                }
                try {
                    nsdManager.resolveService(serviceInfo, resolveListener)
                } catch (t: Throwable) {
                    Log.w(TAG, "nsdManager.resolveService threw: ${t.message}")
                    if (resumed.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(null)
                    }
                }
            }
        }
    }

    private fun resolveDirectByName(serviceInfo: NsdServiceInfo): DiscoveredSmbHost? {
        val name = serviceInfo.serviceName.orEmpty()
        if (name.isBlank()) return null
        val hostName = if (name.endsWith(".local")) name else "$name.local"
        val addr = resolveIpv4ByName(hostName) ?: return null
        val host = addr.hostAddress ?: return null
        return DiscoveredSmbHost(
            name = name,
            host = host,
            port = if (serviceInfo.port > 0) serviceInfo.port else DEFAULT_SMB_PORT,
        )
    }

    private fun resolveIpv4ByName(hostName: String): InetAddress? = runCatching {
        InetAddress.getAllByName(hostName).firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
    }.getOrNull()

    private fun pickBestAddress(addresses: List<InetAddress>, serviceName: String? = null): InetAddress? {
        val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        if (ipv4 != null) return ipv4

        if (!serviceName.isNullOrBlank()) {
            val resolvedIpv4 = resolveIpv4ByName(if (serviceName.endsWith(".local")) serviceName else "$serviceName.local")
            if (resolvedIpv4 != null) return resolvedIpv4
        }

        val nonLoopback = addresses.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        if (nonLoopback != null) {
            val hostName = nonLoopback.hostName
            if (!hostName.isNullOrBlank() && hostName != nonLoopback.hostAddress) {
                val resolvedIpv4 = resolveIpv4ByName(hostName)
                if (resolvedIpv4 != null) return resolvedIpv4
            }
            return nonLoopback
        }

        return addresses.firstOrNull { !it.isLoopbackAddress }
    }

    private fun createMulticastLock(): WifiManager.MulticastLock? {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return wifi?.createMulticastLock("gyro-smb-discovery")?.apply {
            setReferenceCounted(false)
        }
    }

    private fun probeWsDiscovery(onHostDiscovered: (DiscoveredSmbHost) -> Unit) {
        val socket = runCatching { DatagramSocket() }.getOrNull() ?: return
        try {
            socket.broadcast = true
            socket.soTimeout = 1_000

            val messageId1 = UUID.randomUUID().toString()
            val messageId2 = UUID.randomUUID().toString()

            // 1. Wildcard probe (匹配支持 WS-Discovery 的所有设备)
            val wildcardProbe = """<?xml version="1.0" encoding="utf-8"?>
<soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope"
               xmlns:wsa="http://schemas.xmlsoap.org/ws/2004/08/addressing"
               xmlns:wsd="http://schemas.xmlsoap.org/ws/2005/04/discovery">
  <soap:Header>
    <wsa:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</wsa:To>
    <wsa:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</wsa:Action>
    <wsa:MessageID>urn:uuid:$messageId1</wsa:MessageID>
  </soap:Header>
  <soap:Body>
    <wsd:Probe/>
  </soap:Body>
</soap:Envelope>""".trimIndent().toByteArray(Charsets.UTF_8)

            // 2. Windows Computer probe (定向匹配 pub:Computer)
            val computerProbe = """<?xml version="1.0" encoding="utf-8"?>
<soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope"
               xmlns:wsa="http://schemas.xmlsoap.org/ws/2004/08/addressing"
               xmlns:wsd="http://schemas.xmlsoap.org/ws/2005/04/discovery"
               xmlns:pub="http://schemas.microsoft.com/windows/pub/2005/07">
  <soap:Header>
    <wsa:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</wsa:To>
    <wsa:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</wsa:Action>
    <wsa:MessageID>urn:uuid:$messageId2</wsa:MessageID>
  </soap:Header>
  <soap:Body>
    <wsd:Probe>
      <wsd:Types>pub:Computer</wsd:Types>
    </wsd:Probe>
  </soap:Body>
</soap:Envelope>""".trimIndent().toByteArray(Charsets.UTF_8)

            val targets = mutableSetOf<InetAddress>()
            runCatching { targets.add(InetAddress.getByName(WS_DISCOVERY_MULTICAST_IP)) }
            runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
            runCatching {
                NetworkInterface.getNetworkInterfaces()?.asSequence()?.forEach { iface ->
                    if (iface.isUp && !iface.isLoopback) {
                        iface.interfaceAddresses.mapNotNull { it.broadcast }.forEach { targets.add(it) }
                    }
                }
            }

            for (target in targets) {
                runCatching {
                    socket.send(DatagramPacket(wildcardProbe, wildcardProbe.size, target, WS_DISCOVERY_PORT))
                    socket.send(DatagramPacket(computerProbe, computerProbe.size, target, WS_DISCOVERY_PORT))
                }
            }

            val buf = ByteArray(8192)
            val packet = DatagramPacket(buf, buf.size)
            val deadline = System.currentTimeMillis() + WS_DISCOVERY_TIMEOUT_MS

            while (System.currentTimeMillis() < deadline) {
                try {
                    socket.receive(packet)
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
        } finally {
            socket.close()
        }
    }

    companion object {
        private const val TAG = "Gyro/SmbDiscovery"
        private const val SERVICE_TYPE = "_smb._tcp."
        private const val DEFAULT_SMB_PORT = 445
        private const val WS_DISCOVERY_MULTICAST_IP = "239.255.255.250"
        private const val WS_DISCOVERY_PORT = 3702
        const val DEFAULT_DISCOVER_TIMEOUT_MS = 8_000L
        private const val RESOLVE_TIMEOUT_MS = 2_500L
        private const val RESOLVE_DRAIN_MS = 2_000L
        private const val WS_DISCOVERY_TIMEOUT_MS = 4_000L

        internal fun parseWsDiscoveryName(xml: String): String? {
            // 1. 匹配 Windows 在 Scopes 中发布的计算机名称：http://www.microsoft.com/windows/netbios/name/COMPUTER_NAME
            val scopeMatch = Regex("""/windows/netbios/name/([^\s<]+)""", RegexOption.IGNORE_CASE).find(xml)
            if (scopeMatch != null) {
                val name = scopeMatch.groupValues[1].trim()
                if (name.isNotBlank()) return name
            }
            // 2. 泛用 netbios 前缀
            val netbiosMatch = Regex("""netbios(?:/name/|:)([^\s<]+)""", RegexOption.IGNORE_CASE).find(xml)
            if (netbiosMatch != null) {
                val name = netbiosMatch.groupValues[1].trim()
                if (name.isNotBlank()) return name
            }
            // 3. 匹配 ComputerName 标签
            val computerNameMatch = Regex("""<[^:]*:?ComputerName>([^<]+)</""", RegexOption.IGNORE_CASE).find(xml)
            if (computerNameMatch != null) {
                val name = computerNameMatch.groupValues[1].trim()
                if (name.isNotBlank()) return name
            }
            return null
        }

        internal fun cleanServiceType(rawType: String?): String {
            val type = rawType.orEmpty()
                .trim()
                .trimStart('.')
            val withDot = if (type.endsWith(".")) type else "$type."
            return if (withDot.isNotBlank() && withDot != ".") withDot else SERVICE_TYPE
        }

        internal fun sanitizeServiceInfo(serviceInfo: NsdServiceInfo): NsdServiceInfo =
            NsdServiceInfo().apply {
                serviceName = serviceInfo.serviceName
                serviceType = cleanServiceType(serviceInfo.serviceType)
            }

        internal fun deduplicateHosts(hosts: List<DiscoveredSmbHost>): List<DiscoveredSmbHost> =
            hosts.distinctBy { it.host to it.port }
                .sortedBy { it.name.lowercase(Locale.US) }
    }
}
