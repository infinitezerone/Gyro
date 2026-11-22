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
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    /** 在 [timeoutMs] 内扫描局域网中的 `_smb._tcp.` 服务并解析其 IP 与端口。 */
    suspend fun discover(timeoutMs: Long = DISCOVER_TIMEOUT_MS): List<DiscoveredSmbHost> =
        withContext(ioDispatcher) {
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
                ?: return@withContext emptyList()
            val multicastLock = createMulticastLock()
            val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
            val resolved = Collections.synchronizedList(mutableListOf<DiscoveredSmbHost>())
            val seenNames = Collections.synchronizedSet(mutableSetOf<String>())
            val resolveJobs = Collections.synchronizedList(mutableListOf<Job>())
            val startSignal = CompletableDeferred<Boolean>()
            val discoveryActive = AtomicBoolean(false)

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    discoveryActive.set(true)
                    startSignal.complete(true)
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val key = serviceInfo.serviceName.orEmpty()
                    if (key.isEmpty() || !seenNames.add(key)) return
                    resolveJobs += scope.launch {
                        resolveService(nsdManager, serviceInfo)?.let { resolved.add(it) }
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                override fun onDiscoveryStopped(serviceType: String) {
                    discoveryActive.set(false)
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "NSD startDiscovery failed: errorCode=$errorCode")
                    discoveryActive.set(false)
                    startSignal.complete(false)
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "NSD stopDiscovery failed: errorCode=$errorCode")
                    discoveryActive.set(false)
                }
            }

            try {
                runCatching { multicastLock?.acquire() }
                nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
                val started = withTimeoutOrNull(START_TIMEOUT_MS) { startSignal.await() } ?: false
                if (started) {
                    kotlinx.coroutines.delay(timeoutMs)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "NSD SMB discovery failed: ${t.message}")
            } finally {
                if (discoveryActive.get()) {
                    runCatching { nsdManager.stopServiceDiscovery(listener) }
                }
                withTimeoutOrNull(RESOLVE_DRAIN_MS) {
                    resolveJobs.toList().joinAll()
                }
                scope.cancel()
                runCatching { multicastLock?.release() }
            }

            val hosts = deduplicateHosts(resolved)
            Log.i(TAG, "NSD SMB discovery finished: ${hosts.size} host(s)")
            hosts
        }

    private suspend fun resolveService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): DiscoveredSmbHost? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        resolveApi34(nsdManager, serviceInfo)
    } else {
        resolveLegacy(nsdManager, serviceInfo)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun resolveApi34(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): DiscoveredSmbHost? {
        val callbackRef = AtomicReference<NsdManager.ServiceInfoCallback?>()
        return try {
            withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val resumed = AtomicBoolean(false)
                    val callback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            if (resumed.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(null)
                            }
                        }

                        override fun onServiceUpdated(updated: NsdServiceInfo) {
                            val addr = pickBestAddress(updated.hostAddresses) ?: return
                            val host = addr.hostAddress ?: return
                            val result = DiscoveredSmbHost(
                                name = updated.serviceName.orEmpty().ifBlank { host },
                                host = host,
                                port = if (updated.port > 0) updated.port else DEFAULT_SMB_PORT,
                            )
                            if (resumed.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(result)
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
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(null)
                        }
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val addr = info.host?.takeIf { !it.isLoopbackAddress }
                        val host = addr?.hostAddress
                        val result = if (host != null) {
                            DiscoveredSmbHost(
                                name = info.serviceName.orEmpty().ifBlank { host },
                                host = host,
                                port = if (info.port > 0) info.port else DEFAULT_SMB_PORT,
                            )
                        } else {
                            null
                        }
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(result)
                        }
                    }
                }
                nsdManager.resolveService(serviceInfo, resolveListener)
            }
        }
    }

    private fun pickBestAddress(addresses: List<InetAddress>): InetAddress? =
        addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?: addresses.firstOrNull { !it.isLoopbackAddress }

    private fun createMulticastLock(): WifiManager.MulticastLock? {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return wifi?.createMulticastLock("gyro-smb-discovery")?.apply {
            setReferenceCounted(false)
        }
    }

    internal companion object {
        private const val TAG = "Gyro/SmbDiscovery"
        private const val SERVICE_TYPE = "_smb._tcp."
        private const val DEFAULT_SMB_PORT = 445
        private const val START_TIMEOUT_MS = 1_000L
        private const val DISCOVER_TIMEOUT_MS = 3_500L
        private const val RESOLVE_TIMEOUT_MS = 1_500L
        private const val RESOLVE_DRAIN_MS = 1_000L

        internal fun deduplicateHosts(hosts: List<DiscoveredSmbHost>): List<DiscoveredSmbHost> =
            hosts.distinctBy { it.host to it.port }
                .sortedBy { it.name.lowercase(Locale.US) }
    }
}
