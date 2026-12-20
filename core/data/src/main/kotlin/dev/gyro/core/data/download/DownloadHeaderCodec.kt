package dev.gyro.core.data.download

import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Storage codec for per-task request headers. Non-sensitive headers (User-Agent, Referer) are
 * stored as plain JSON; credentials (Cookie, Authorization...) must go through the encrypted
 * column instead. The two sets never share a blob.
 */
internal object DownloadHeaderCodec {

    private val SENSITIVE_NAMES = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
    )
    private val NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")

    fun isSensitive(name: String): Boolean = name.lowercase(Locale.ROOT) in SENSITIVE_NAMES

    /** Drops malformed names/values and CR/LF injection attempts before anything is persisted. */
    fun sanitize(headers: Map<String, String>): Map<String, String> = buildMap {
        for ((rawName, value) in headers) {
            val name = rawName.trim()
            if (name.isEmpty() || name.length > 128 || !NAME.matches(name)) continue
            if (value.any { it == '\r' || it == '\n' || it == '\u0000' } || value.length > 8192) continue
            put(name, value.trim())
        }
    }

    fun encode(headers: Map<String, String>): String? {
        if (headers.isEmpty()) return null
        return buildJsonObject { headers.forEach { (name, value) -> put(name, value) } }.toString()
    }

    fun decode(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val element = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((name, value) in element) {
                val text = (value as? JsonPrimitive)?.contentOrNull ?: continue
                if (text.isNotEmpty()) put(name, text)
            }
        }
    }
}
