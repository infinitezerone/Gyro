package dev.gyro.core.model

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 应用内远程播放 URI 的构造与解析。
 *
 * 形如 `gyrodav://<sourceId>/<encoded/path>` 与 `gyrosmb://<sourceId>/<encoded/path>`：
 * - [RemoteSource.id] 间接引用来源配置，凭据永不进入 URI；
 * - path 为相对来源根的规范路径，逐段 URL 编码后拼接；
 * - 该 URI 是 playback_history 的稳定主键：NAS 换 IP 只需改来源配置，断点续播不受影响。
 */
object RemoteUri {

    const val SCHEME_WEBDAV = "gyrodav"
    const val SCHEME_SMB = "gyrosmb"
    const val SCHEME_OPENLIST = "gyroopenlist"

    fun build(type: RemoteSourceType, sourceId: String, path: String): String {
        val scheme = when (type) {
            RemoteSourceType.WEBDAV -> SCHEME_WEBDAV
            RemoteSourceType.SMB -> SCHEME_SMB
            RemoteSourceType.OPENLIST -> SCHEME_OPENLIST
        }
        val encodedPath = path.trim('/')
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment -> URLEncoder.encode(segment, Charsets.UTF_8) }
        return if (encodedPath.isEmpty()) {
            "$scheme://$sourceId"
        } else {
            "$scheme://$sourceId/$encodedPath"
        }
    }

    fun isRemoteUri(uriString: String): Boolean = typeOf(uriString) != null

    fun type(uriString: String): RemoteSourceType? = typeOf(uriString)

    fun sourceId(uriString: String): String? = parts(uriString)?.first

    /** 解码后的规范路径（以 `/` 开头），根目录返回空串。 */
    fun path(uriString: String): String? = parts(uriString)?.second

    /** 返回远程文件所在上级目录路径（以 `/` 开头）；位于根目录或非远程 URI 返回 `null`。 */
    fun parentPath(uriString: String): String? {
        val current = path(uriString)?.trimEnd('/') ?: return null
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
        return parent.takeIf { it.isNotBlank() }
    }

    /** 基于来源 ID 与路径生成稳定的 64 位 FNV-1a 标识，避免 32 位 `hashCode()` 碰撞。 */
    fun stableItemId(sourceId: String, path: String): Long {
        var hash = 0xcbf29ce484222325uL
        val key = "$sourceId:$path"
        for (i in key.indices) {
            hash = hash xor key[i].code.toULong()
            hash *= 0x100000001b3uL
        }
        return hash.toLong()
    }

    private fun typeOf(uriString: String): RemoteSourceType? = when {
        uriString.startsWith("$SCHEME_WEBDAV://") -> RemoteSourceType.WEBDAV
        uriString.startsWith("$SCHEME_SMB://") -> RemoteSourceType.SMB
        uriString.startsWith("$SCHEME_OPENLIST://") -> RemoteSourceType.OPENLIST
        else -> null
    }

    private fun parts(uriString: String): Pair<String, String>? {
        val type = typeOf(uriString) ?: return null
        val schemePrefix = "${uriString.substringBefore("://")}://"
        val rest = uriString.removePrefix(schemePrefix)
        val sourceId = rest.substringBefore('/')
        if (sourceId.isEmpty()) return null
        val encodedPath = rest.substringAfter('/', missingDelimiterValue = "")
        val decoded = encodedPath.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment -> URLDecoder.decode(segment, Charsets.UTF_8) }
        return sourceId to "/$decoded".let { if (decoded.isEmpty()) "" else it }
    }
}
