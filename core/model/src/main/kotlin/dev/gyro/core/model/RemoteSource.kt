package dev.gyro.core.model

/** 远程文件来源的协议类型。 */
enum class RemoteSourceType {
    /** 支持 SMB2/3（不含 SMB1）。 */
    SMB,

    WEBDAV,

    /** OpenList / Alist v3 REST API。 */
    OPENLIST,
}

/** 各协议的默认端口（来源未填端口时使用）。 */
val RemoteSourceType.defaultPort: Int
    get() = when (this) {
        RemoteSourceType.SMB -> 445
        RemoteSourceType.WEBDAV -> 80
        RemoteSourceType.OPENLIST -> 5244
    }

/**
 * 一个可浏览的远程文件来源配置。
 *
 * 协议特有字段统一收敛在 [params]（sealed），平铺访问器保留供下游渐进迁移。
 * 凭据（[username]/[password]）只在内存模型中为明文；持久化层负责用 Keystore 加密后落库。
 * 播放 URI 通过 [RemoteUri] 以 [id] 间接引用本配置，凭据永不进入 URI。
 */
data class RemoteSource(
    val id: String,
    val type: RemoteSourceType,
    val name: String,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val isAnonymous: Boolean = false,
    /** 协议特有参数；构造方须保证其 [RemoteSourceParams.kind] 与 [type] 一致。 */
    val params: RemoteSourceParams = RemoteSourceParams.defaultFor(type),
    val createdAtEpochMs: Long = 0L,
    /** 是否已持久化非空密码；UI 层据此前置显示掩码态，无需持有明文密码。 */
    val hasPassword: Boolean = password.isNotEmpty(),
) {
    // —— 协议特有字段的平铺兼容访问器：SMB/WebDAV 字段读其他协议时返回空值 ——

    /** SMB 共享名（如 `media`）；其他协议为空串。 */
    val share: String
        get() = (params as? RemoteSourceParams.Smb)?.share.orEmpty()

    /** WebDAV / OpenList 起始路径（如 `/dav`）；其他协议为空串。 */
    val basePath: String
        get() = (params as? RemoteSourceParams.WebDav)?.basePath
            ?: (params as? RemoteSourceParams.OpenList)?.basePath
            ?: ""

    /** SMB 域/工作组；其他协议为空串。 */
    val domain: String
        get() = (params as? RemoteSourceParams.Smb)?.domain.orEmpty()

    /** WebDAV / OpenList 走 HTTPS；SMB 恒为 false。 */
    val useTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.useTls) ||
            (params is RemoteSourceParams.OpenList && params.useTls)

    /** WebDAV 自定义请求头原文（每行 `Name: value`）；其他协议恒为空串。 */
    val customHeaders: String
        get() = (params as? RemoteSourceParams.WebDav)?.customHeaders.orEmpty()

    /** WebDAV / OpenList HTTPS 自签名证书时跳过证书校验；SMB 恒为 false。 */
    val allowSelfSignedTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.allowSelfSignedTls) ||
            (params is RemoteSourceParams.OpenList && params.allowSelfSignedTls)
    /** 浏览与播放用的根显示路径。 */
    val rootLabel: String
        get() = when (type) {
            RemoteSourceType.SMB -> if (share.isBlank()) "//$host" else "//$host/$share"
            RemoteSourceType.WEBDAV,
            RemoteSourceType.OPENLIST -> "${if (useTls) "https" else "http"}://$host:$port${basePath.ifBlank { "/" }}"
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

/**
 * 建立连接所需的全部参数，不含 [RemoteSource.name] 等纯展示字段。
 *
 * 保存配置时用它判断是否需要中断正在进行的播放：改名、排序之类的改动不应让用户
 * 重新连接并重新缓冲。
 */
data class RemoteConnectionKey(
    val type: RemoteSourceType,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val isAnonymous: Boolean,
    val params: RemoteSourceParams,
)

val RemoteSource.connectionKey: RemoteConnectionKey
    get() = RemoteConnectionKey(
        type = type,
        host = host,
        port = port,
        username = username,
        password = password,
        isAnonymous = isAnonymous,
        params = params,
    )
