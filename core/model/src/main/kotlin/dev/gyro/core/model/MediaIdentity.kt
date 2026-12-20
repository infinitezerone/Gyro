package dev.gyro.core.model

import java.net.URLDecoder
import java.util.Locale

/**
 * Canonical identity strings for playback-related state.
 *
 * A media item has ONE identity independent of the URI used to fetch it: a remote-source
 * reference (sourceId + path), an M3U/HTTP URL, or a local-file content fingerprint. Remote
 * streams, a downloaded copy and the local file are therefore just interchangeable sources for
 * the same progress/resume record.
 */
object MediaIdentity {

    /**
     * Common expiring/signature query parameters (lowercase). They are stripped from HTTP URL
     * identities so a freshly signed URL for the same playlist entry still maps to the same
     * progress row. Unknown signatures remain part of the URL; an occasional identity drift is
     * acceptable rather than over-normalizing.
     */
    private val SIGNATURE_QUERY_PARAMS = setOf(
        "expires", "expire", "expiry", "exp",
        "token", "access_token", "accesstoken", "access-token", "auth_token", "auth",
        "sign", "signature", "sig", "signed",
        "key", "api_key", "apikey", "access_key", "accesskey",
        "policy", "key-pair-id", "nonce",
        "ossaccesskeyid", "security-token",
        "x-amz-algorithm", "x-amz-credential", "x-amz-date", "x-amz-expires",
        "x-amz-security-token", "x-amz-signature", "x-amz-signedheaders",
        "x-goog-algorithm", "x-goog-credential", "x-goog-date", "x-goog-expires",
        "x-goog-signature", "x-goog-signedheaders",
    )

    /** Identity for a URI that already is a stable source reference (remote URI or HTTP URL). */
    fun fromStableReference(uriString: String): String? {
        val trimmed = uriString.trim()
        val type = RemoteUri.type(trimmed)
        if (type != null) {
            val sourceId = RemoteUri.sourceId(trimmed) ?: return null
            val path = RemoteUri.path(trimmed) ?: return null
            return RemoteUri.build(type, sourceId, path)
        }
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            normalizeHttpUrl(trimmed)
        } else {
            null
        }
    }

    /** Strips fragments and known expiring/signature query params from an HTTP(S) URL. */
    fun normalizeHttpUrl(url: String): String {
        val withoutFragment = url.trim().substringBefore('#')
        val queryStart = withoutFragment.indexOf('?')
        if (queryStart < 0) return withoutFragment
        val base = withoutFragment.substring(0, queryStart)
        val query = withoutFragment.substring(queryStart + 1)
        val kept = query.split('&').filter { part ->
            if (part.isEmpty()) return@filter false
            val rawName = part.substringBefore('=')
            val name = runCatching { URLDecoder.decode(rawName, "UTF-8") }
                .getOrDefault(rawName)
                .lowercase(Locale.ROOT)
            name !in SIGNATURE_QUERY_PARAMS
        }
        return if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")
    }

    /** Content fingerprint identity for a local file (size + OpenSubtitles hash / Thunder CID). */
    fun fromFingerprint(fingerprint: VideoFingerprint): String? {
        val openSubs = fingerprint.openSubtitlesHash?.trim()?.takeIf { it.isNotEmpty() }
        val thunder = fingerprint.thunderCid?.trim()?.takeIf { it.isNotEmpty() }
        if (openSubs == null && thunder == null) return null
        return "local:${fingerprint.fileSizeBytes}:${openSubs.orEmpty()}:${thunder.orEmpty()}"
    }

    fun isLocalFingerprint(identity: String): Boolean = identity.startsWith("local:")
}
