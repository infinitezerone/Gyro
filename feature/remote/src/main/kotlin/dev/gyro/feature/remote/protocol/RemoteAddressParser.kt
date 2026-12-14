package dev.gyro.feature.remote.protocol

import dev.gyro.feature.remote.PasswordInputState
import dev.gyro.feature.remote.RemoteSourceForm
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * 无状态地址解析器：将完整 URL、裸地址（`host:port/path`、`[IPv6]:port`、UNC `\\NAS\share`）
 * 与剪贴板地址归一化到 [RemoteSourceForm]，具体协议字段映射委托给 [RemoteProtocolSpec]。
 */
internal object RemoteAddressParser {

    /** 识别剪贴板内容是否为合法的远程服务器地址，返回标准化展示文案。 */
    fun extractClipboardServerUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || "\n" in trimmed || "\r" in trimmed || "://" !in trimmed) return null
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme !in RemoteProtocolSpec.supportedSchemes) return null
        if (parsed.host.isNullOrBlank()) return null
        return trimmed
    }

    /** 完整 URL 或裸地址的统一归一化入口；无法识别为合法结构时返回 null。 */
    fun normalizeHostInput(form: RemoteSourceForm): RemoteSourceForm? {
        if (form.host.isBlank()) return null
        return parseHostUrl(form, form.host) ?: parseBareAddress(form, form.host)
    }

    fun parseHostUrl(form: RemoteSourceForm, raw: String): RemoteSourceForm? {
        val trimmed = raw.trim()
        if ("://" !in trimmed) return null
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val spec = RemoteProtocolSpec.forScheme(scheme, form.type) ?: return null
        val parsedHost = parsed.host?.takeIf { it.isNotBlank() } ?: return null
        val (parsedUsername, parsedPassword) = parseUserInfo(parsed.rawUserInfo)
        val hasCredential = parsedUsername != null
        val useTls = spec.isTlsScheme(scheme)
        val nextParams = spec.applyParsedUrl(form.params, parsed.path, useTls)
        val resolvedPort = if (parsed.port > 0) parsed.port else spec.defaultPort(useTls)
        return form.copy(
            params = nextParams,
            name = form.name.ifBlank { parsedHost },
            host = parsedHost,
            port = resolvedPort.toString(),
            isAnonymous = if (hasCredential) false else form.isAnonymous,
            username = parsedUsername ?: form.username,
            passwordState = if (hasCredential && parsedPassword != null) {
                PasswordInputState.Editing(parsedPassword)
            } else {
                form.passwordState
            },
        )
    }

    /**
     * 解析不带协议头的裸地址：`host:port`、`host:port/path`、`host/path`、`[IPv6]:port`、UNC `\\NAS\share`。
     * 保守策略：结构无法确认为合法地址（如 `fe80::1`、`host:abc`）时返回 null，表单保持原样，不误拆输入。
     */
    fun parseBareAddress(form: RemoteSourceForm, raw: String): RemoteSourceForm? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || "://" in trimmed) return null
        // 反斜杠归一（Windows UNC 复制与手输混合），并剥离 UNC 的前导双斜杠。
        val noLeadingSlashes = trimmed.replace('\\', '/').removePrefix("//")
        if (noLeadingSlashes.isEmpty()) return null
        val slashIdx = noLeadingSlashes.indexOf('/')
        val address = if (slashIdx >= 0) noLeadingSlashes.substring(0, slashIdx) else noLeadingSlashes
        val pathPart = if (slashIdx >= 0) noLeadingSlashes.substring(slashIdx) else ""
        val (hostPart, portPart) = splitHostAndPort(address) ?: return null

        // 地址显式带端口时才覆盖，不冲掉用户手填端口。
        val nextParams = RemoteProtocolSpec.forType(form.type).applyBarePath(form.params, pathPart)
        return form.copy(
            params = nextParams,
            host = hostPart,
            port = portPart ?: form.port,
        )
    }

    private fun splitHostAndPort(address: String): Pair<String, String?>? {
        if (address.isEmpty()) return null
        val result = when {
            address.startsWith("[") -> {
                val end = address.indexOf(']')
                if (end < 0) return null
                val ipv6 = address.substring(1, end)
                if (ipv6.isBlank()) return null
                val rest = address.substring(end + 1)
                when {
                    rest.isEmpty() -> ipv6 to null
                    rest.startsWith(":") -> {
                        val port = rest.substring(1)
                        if (!isBarePort(port)) return null
                        ipv6 to port
                    }
                    else -> return null
                }
            }
            else -> {
                val colonIdx = address.indexOf(':')
                if (colonIdx < 0) {
                    address to null
                } else {
                    val port = address.substring(colonIdx + 1)
                    // 冒号后不是合法端口时整体不拆（保护 `fe80::1` 等未加括号的 IPv6）
                    if (!isBarePort(port)) return null
                    address.substring(0, colonIdx) to port
                }
            }
        }
        val hostPart = result.first
        if (hostPart.isBlank() || hostPart.any { it.isWhitespace() }) return null
        return result
    }

    private fun isBarePort(value: String): Boolean =
        value.isNotEmpty() && value.all(Char::isDigit) && value.toIntOrNull() in 1..65535

    private fun parseUserInfo(rawUserInfo: String?): Pair<String?, String?> {
        if (rawUserInfo.isNullOrBlank()) return null to null
        val colonIdx = rawUserInfo.indexOf(':')
        val rawUser = if (colonIdx >= 0) rawUserInfo.substring(0, colonIdx) else rawUserInfo
        val rawPass = if (colonIdx >= 0) rawUserInfo.substring(colonIdx + 1) else null
        val decodedUser = decodeUriPart(rawUser).takeIf { it.isNotBlank() } ?: return null to null
        val decodedPass = rawPass?.let(::decodeUriPart)
        return decodedUser to decodedPass
    }

    private fun decodeUriPart(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
}
