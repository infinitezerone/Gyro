package dev.gyro.core.model

/** 远程文件来源的协议类型。 */
enum class RemoteSourceType {
    /** SMB2/3 网络共享（NAS、Windows 共享）。 */
    SMB,

    /** WebDAV（HTTP/HTTPS）。 */
    WEBDAV,
}

/** 各协议的默认端口（来源未填端口时使用）。 */
val RemoteSourceType.defaultPort: Int
    get() = when (this) {
        RemoteSourceType.SMB -> 445
        RemoteSourceType.WEBDAV -> 80
    }

/**
 * 一个可浏览的远程文件来源配置。
 *
 * 凭据（[username]/[password]）只在内存模型中为明文；持久化层负责用 Keystore 加密后落库。
 * 播放 URI 通过 [RemoteUri] 以 [id] 间接引用本配置，凭据永不进入 URI。
 */
data class RemoteSource(
    val id: String,
    val type: RemoteSourceType,
    val name: String,
    val host: String,
    val port: Int,
    /** SMB 共享名（如 `media`）；其他协议为空串。 */
    val share: String = "",
    /** WebDAV 起始路径（如 `/dav`）。 */
    val basePath: String = "",
    val username: String = "",
    val password: String = "",
    /** SMB 域/工作组，默认空。 */
    val domain: String = "",
    val isAnonymous: Boolean = false,
    /** WebDAV 走 HTTPS；SMB 恒为 false。 */
    val useTls: Boolean = false,
    /** WebDAV 自定义请求头原文（每行 `Name: value`）；SMB 恒为空串。 */
    val customHeaders: String = "",
    /** WebDAV HTTPS 自签名证书时跳过证书校验。 */
    val allowSelfSignedTls: Boolean = false,
    val createdAtEpochMs: Long = 0L,
    /** 是否已持久化非空密码；UI 层据此前置显示掩码态，无需持有明文密码。 */
    val hasPassword: Boolean = password.isNotEmpty(),
) {
    /** 浏览与播放用的根显示路径。 */
    val rootLabel: String
        get() = when (type) {
            RemoteSourceType.SMB -> if (share.isBlank()) "//$host" else "//$host/$share"
            RemoteSourceType.WEBDAV -> "${if (useTls) "https" else "http"}://$host:$port${basePath.ifBlank { "/" }}"
        }

    /** 是否属于仅在局域网环境可达的主机地址（内网 IP / `.local` / `localhost`）。 */
    val isLocalAddress: Boolean
        get() = isPrivateOrLocalHost(host)

    companion object {
        fun isPrivateOrLocalHost(host: String): Boolean {
            val h = host.trim().trimStart('[').trimEnd(']').lowercase()
            if (h.isEmpty()) return false
            if (h == "localhost" || h.endsWith(".local")) return true
            if (h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) return true
            val parts = h.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            val a = octets[0]
            val b = octets[1]
            return a == 10 ||
                a == 127 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
        }
    }
}
