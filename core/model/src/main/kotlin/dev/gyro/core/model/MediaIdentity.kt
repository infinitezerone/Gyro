package dev.gyro.core.model

/**
 * Canonical identity strings for playback-related state.
 *
 * A media item has ONE identity independent of the URI used to fetch it: a remote-source
 * reference (sourceId + path), an M3U/HTTP URL, or a local-file content fingerprint. Remote
 * streams, a downloaded copy and the local file are therefore just interchangeable sources for
 * the same progress/resume record.
 */
object MediaIdentity {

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
            trimmed
        } else {
            null
        }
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
