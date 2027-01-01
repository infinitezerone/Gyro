package dev.gyro.core.common.media

import java.security.MessageDigest

/**
 * Canonical cache-key derivation for remote video posters. Shared by the browser sniffer's poster
 * prefetch cache and the notification artwork lookup so both paths hit the same Coil cache entry.
 */
object StreamPosterKey {
    fun normalize(uriString: String): String =
        uriString.trim().substringBefore('#').substringBefore('?')

    fun of(uriString: String): String {
        val normalized = normalize(uriString)
        if (normalized.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("v2:$normalized".toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append("0123456789abcdef"[value ushr 4])
                append("0123456789abcdef"[value and 0x0F])
            }
        }
        return "stream_poster_$hex"
    }
}
