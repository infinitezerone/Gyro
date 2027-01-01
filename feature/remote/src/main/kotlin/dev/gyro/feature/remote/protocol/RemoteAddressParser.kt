package dev.gyro.feature.remote.protocol

import dev.gyro.feature.remote.PasswordInputState
import dev.gyro.feature.remote.RemoteSourceForm
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Stateless address parser: normalizes full URLs and bare addresses (`host:port/path`, `[IPv6]:port`, UNC `\\NAS\share`)
 * and clipboard addresses into [RemoteSourceForm]; protocol-specific field mapping is delegated to [RemoteProtocolSpec].
 */
internal object RemoteAddressParser {

    /** Detects whether clipboard content is a valid remote server address and returns normalized display text. */
    fun extractClipboardServerUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || "\n" in trimmed || "\r" in trimmed || "://" !in trimmed) return null
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme !in RemoteProtocolSpec.supportedSchemes) return null
        if (parsed.host.isNullOrBlank()) return null
        return trimmed
    }

    /** Unified normalization entry for full URLs or bare addresses; returns null when the structure is not recognized as valid. */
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
     * Parses a bare address without a scheme: `host:port`, `host:port/path`, `host/path`, `[IPv6]:port`, UNC `\\NAS\share`.
     * Conservative policy: return null when the structure cannot be confirmed valid (e.g. `fe80::1`, `host:abc`) and leave the form as-is, never mis-splitting input.
     */
    fun parseBareAddress(form: RemoteSourceForm, raw: String): RemoteSourceForm? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || "://" in trimmed) return null
        // Normalize backslashes (mixed Windows UNC copy and manual input) and strip the UNC leading double slash.
        val noLeadingSlashes = trimmed.replace('\\', '/').removePrefix("//")
        if (noLeadingSlashes.isEmpty()) return null
        val slashIdx = noLeadingSlashes.indexOf('/')
        val address = if (slashIdx >= 0) noLeadingSlashes.substring(0, slashIdx) else noLeadingSlashes
        val pathPart = if (slashIdx >= 0) noLeadingSlashes.substring(slashIdx) else ""
        val (hostPart, portPart) = splitHostAndPort(address) ?: return null

        // Only overwrite the port when the address explicitly has one; do not wipe a manually typed port.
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
                    // Do not split when what follows the colon is not a valid port (protects unbracketed IPv6 like `fe80::1`)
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
