package dev.gyro.engine.session

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.uriPrefix
import dev.gyro.engine.trace.EngineLog
import java.util.Locale

/**
 * Categorization of media target location for cache sizing.
 */
enum class MediaTargetType {
    /** Local on-device storage (file://, content://, raw filesystem paths). */
    LOCAL,

    /** Private LAN sources (SMB, WebDAV, local private IP addresses). */
    LOCAL_NAS,

    /** Public internet streams (HTTP, HTTPS, RTSP, etc.). */
    PUBLIC_NETWORK,
}

enum class DeviceRamTier {
    LOW,    // <= 4GB or isLowRamDevice
    MEDIUM, // 6GB - 8GB
    HIGH,   // >= 12GB
}

data class DemuxerCacheAllocation(
    val forwardBytes: Long,
    val backBytes: Long,
    val readaheadSecs: Int,
    val targetType: MediaTargetType,
    val isMetered: Boolean,
    val ramTier: DeviceRamTier,
)

/**
 * Dynamically evaluates optimal mpv demuxer cache sizing based on:
 * 1. Target source location (Local storage vs. Local LAN NAS vs. Public Network Stream).
 * 2. Network Metering Status (Metered cellular data vs. unmetered Wi-Fi / Ethernet).
 * 3. Device Physical Memory (Total RAM & Low-RAM device flags).
 */
object DemuxerCacheEvaluator {
    private const val TAG = "DemuxerCacheEvaluator"
    private const val MB = 1024L * 1024L

    // Local / LAN schemes. Application-owned prefixes come from the single source of truth in
    // :core:model, so adding a protocol never requires editing this list.
    private val NAS_SCHEMES = listOf("smb://", "webdav://") + RemoteSourceType.entries.map { it.uriPrefix }
    private val NETWORK_SCHEMES = listOf(
        "http://", "https://", "rtsp://", "rtmp://", "rtp://", "udp://", "tcp://", "ftp://",
    )

    fun resolveTargetType(target: String): MediaTargetType {
        val trimmed = target.trim()
        if (NAS_SCHEMES.any { trimmed.startsWith(it, ignoreCase = true) }) {
            return MediaTargetType.LOCAL_NAS
        }

        val isNetwork = NETWORK_SCHEMES.any { trimmed.startsWith(it, ignoreCase = true) }
        if (!isNetwork) {
            return MediaTargetType.LOCAL
        }

        // Check if the host of http/https/ftp points to a private LAN host or IP
        val host = extractHost(trimmed)
        if (host != null && isPrivateLanHost(host)) {
            return MediaTargetType.LOCAL_NAS
        }

        return MediaTargetType.PUBLIC_NETWORK
    }

    internal fun sanitizeTargetForLog(target: String): String {
        val trimmed = target.trim()
        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx < 0) return trimmed
        val scheme = trimmed.substring(0, schemeIdx + 3)
        val afterScheme = trimmed.substring(schemeIdx + 3)
        val pathStart = afterScheme.indexOfAny(charArrayOf('/', '?', '#'))
        val authority = if (pathStart >= 0) afterScheme.substring(0, pathStart) else afterScheme
        val pathAndRest = if (pathStart >= 0) afterScheme.substring(pathStart) else ""
        val sanitizedAuthority = authority.substringAfterLast('@')
        val sanitizedPath = pathAndRest.substringBefore('?').substringBefore('#')
        return "$scheme$sanitizedAuthority$sanitizedPath"
    }

    internal fun extractHost(url: String): String? {
        val withoutScheme = url.substringAfter("://", "")
        if (withoutScheme.isEmpty()) return null
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        // Strip user info if present e.g. user:pass@host
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) {
            hostPort.substringAfter('[').substringBefore(']')
        } else {
            hostPort.substringBefore(':')
        }
        return host.trim().lowercase(Locale.ROOT).ifEmpty { null }
    }

    internal fun isPrivateLanHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local")) return true
        if (host == "127.0.0.1" || host == "::1") return true
        // IPv6 ULA (fc00::/7) and link-local (fe80::/10)
        if (host.contains(':') && (
                host.startsWith("fc") || host.startsWith("fd") ||
                    host.startsWith("fe8") || host.startsWith("fe9") ||
                    host.startsWith("fea") || host.startsWith("feb")
                )
        ) {
            return true
        }

        // Check IPv4 private subnets (10/8, 100.64/10 CGNAT/Tailscale, 172.16/12, 192.168/16, 169.254/16)
        val parts = host.split(".")
        if (parts.size == 4) {
            val octets = parts.mapNotNull { it.toIntOrNull() }
            if (octets.size == 4 && octets.all { it in 0..255 }) {
                val o1 = octets[0]
                val o2 = octets[1]
                return when {
                    o1 == 10 -> true
                    o1 == 100 && o2 in 64..127 -> true
                    o1 == 192 && o2 == 168 -> true
                    o1 == 172 && o2 in 16..31 -> true
                    o1 == 169 && o2 == 254 -> true
                    else -> false
                }
            }
        }
        return false
    }

    fun resolveRamTier(context: Context?): DeviceRamTier {
        if (context == null) return DeviceRamTier.MEDIUM
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null && am.isLowRamDevice) {
                return DeviceRamTier.LOW
            }
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalGb = memInfo.totalMem.toDouble() / (1024 * 1024 * 1024)
            when {
                totalGb <= 4.2 -> DeviceRamTier.LOW
                totalGb >= 10.5 -> DeviceRamTier.HIGH
                else -> DeviceRamTier.MEDIUM
            }
        }.getOrDefault(DeviceRamTier.MEDIUM)
    }

    fun isMetered(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.isActiveNetworkMetered == true
        }.getOrDefault(false)
    }

    fun evaluate(
        target: String,
        context: Context?,
        explicitRamTier: DeviceRamTier? = null,
        explicitMetered: Boolean? = null,
    ): DemuxerCacheAllocation {
        val targetType = resolveTargetType(target)
        val ramTier = explicitRamTier ?: resolveRamTier(context)
        val isMetered = explicitMetered ?: isMetered(context)

        val (forwardMb, backMb, readaheadSecs) = when (targetType) {
            MediaTargetType.LOCAL -> when (ramTier) {
                DeviceRamTier.LOW -> Triple(24L, 12L, 10)
                DeviceRamTier.MEDIUM -> Triple(32L, 16L, 15)
                DeviceRamTier.HIGH -> Triple(48L, 24L, 20)
            }
            MediaTargetType.LOCAL_NAS -> if (isMetered) {
                Triple(32L, 16L, 10)
            } else {
                when (ramTier) {
                    // High-bitrate 4K REMUX on unmetered home LAN
                    DeviceRamTier.LOW -> Triple(64L, 32L, 20)
                    DeviceRamTier.MEDIUM -> Triple(96L, 48L, 30)
                    DeviceRamTier.HIGH -> Triple(128L, 64L, 45)
                }
            }
            MediaTargetType.PUBLIC_NETWORK -> {
                if (isMetered) {
                    // Cellular or metered Wi-Fi: throttle buffer to save mobile data quotas
                    Triple(32L, 16L, 10)
                } else {
                    // Unmetered Wi-Fi / Ethernet
                    when (ramTier) {
                        DeviceRamTier.LOW -> Triple(64L, 32L, 15)
                        DeviceRamTier.MEDIUM -> Triple(96L, 48L, 25)
                        DeviceRamTier.HIGH -> Triple(128L, 64L, 35)
                    }
                }
            }
        }

        val allocation = DemuxerCacheAllocation(
            forwardBytes = forwardMb * MB,
            backBytes = backMb * MB,
            readaheadSecs = readaheadSecs,
            targetType = targetType,
            isMetered = isMetered,
            ramTier = ramTier
        )
        EngineLog.i(
            TAG,
            "evaluate: target=${sanitizeTargetForLog(target)} -> type=$targetType, ramTier=$ramTier, metered=$isMetered => " +
                "forward=${forwardMb}MB, back=${backMb}MB, readahead=${readaheadSecs}s"
        )
        return allocation
    }
}
