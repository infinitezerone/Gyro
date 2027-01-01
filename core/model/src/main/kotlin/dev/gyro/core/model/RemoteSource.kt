package dev.gyro.core.model

/** Protocol type of a remote file source. */
enum class RemoteSourceType {
    /** Supports SMB2/3 (not SMB1). */
    SMB,

    WEBDAV,

    /** OpenList / Alist v3 REST API. */
    OPENLIST,
}

/** Default port per protocol (used when the source leaves port empty). */
val RemoteSourceType.defaultPort: Int
    get() = when (this) {
        RemoteSourceType.SMB -> 445
        RemoteSourceType.WEBDAV -> 80
        RemoteSourceType.OPENLIST -> 5244
    }

/**
 * A browsable remote file source configuration.
 *
 * Protocol-specific fields converge in [params] (sealed); flat accessors remain for gradual downstream migration.
 * Credentials ([username]/[password]) are plaintext only in the in-memory model; the persistence layer encrypts them with Keystore.
 * Playback URIs reference this config indirectly via [RemoteUri] using [id], so credentials never enter a URI.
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
    /** Protocol-specific parameters; constructors must keep [RemoteSourceParams.kind] consistent with [type]. */
    val params: RemoteSourceParams = RemoteSourceParams.defaultFor(type),
    val createdAtEpochMs: Long = 0L,
    /** Whether a non-empty password is persisted; the UI uses this to show a masked state without holding the plaintext password. */
    val hasPassword: Boolean = password.isNotEmpty(),
) {
    // -- Flat compatibility accessors for protocol-specific fields: SMB/WebDAV fields return empty for other protocols --

    /** SMB share name (e.g. `media`); empty string for other protocols. */
    val share: String
        get() = (params as? RemoteSourceParams.Smb)?.share.orEmpty()

    /** WebDAV / OpenList starting path (e.g. `/dav`); empty string for other protocols. */
    val basePath: String
        get() = (params as? RemoteSourceParams.WebDav)?.basePath
            ?: (params as? RemoteSourceParams.OpenList)?.basePath
            ?: ""

    /** SMB domain/workgroup; empty string for other protocols. */
    val domain: String
        get() = (params as? RemoteSourceParams.Smb)?.domain.orEmpty()

    /** WebDAV / OpenList use HTTPS; always false for SMB. */
    val useTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.useTls) ||
            (params is RemoteSourceParams.OpenList && params.useTls)

    /** Raw WebDAV custom request headers (one `Name: value` per line); always empty for other protocols. */
    val customHeaders: String
        get() = (params as? RemoteSourceParams.WebDav)?.customHeaders.orEmpty()

    /** Skip certificate validation for self-signed HTTPS on WebDAV / OpenList; always false for SMB. */
    val allowSelfSignedTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.allowSelfSignedTls) ||
            (params is RemoteSourceParams.OpenList && params.allowSelfSignedTls)
    /** Root display path used for browsing and playback. */
    val rootLabel: String
        get() = when (type) {
            RemoteSourceType.SMB -> if (share.isBlank()) "//$host" else "//$host/$share"
            RemoteSourceType.WEBDAV,
            RemoteSourceType.OPENLIST -> "${if (useTls) "https" else "http"}://$host:$port${basePath.ifBlank { "/" }}"
        }

    /** Whether this is a host address reachable only on the local network (private IP / `.local` / `localhost`). */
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
 * All parameters needed to connect, excluding presentation-only fields such as [RemoteSource.name].
 *
 * Used when saving a config to decide whether ongoing playback must be interrupted: renaming or reordering should not
 * make the user reconnect and rebuffer.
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
