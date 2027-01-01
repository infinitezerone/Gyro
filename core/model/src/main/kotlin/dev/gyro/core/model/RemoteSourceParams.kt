package dev.gyro.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Protocol-specific parameters. Common fields (host/port/credentials etc.) stay flat in [RemoteSource]; protocol-only fields live in this sealed hierarchy:
 * adding a protocol or field only extends a subclass/property with defaults here, the compiler forces every `when` to cover it, and stored JSON missing fields falls back to defaults with zero migration.
 *
 * Note: sensitive values (e.g. WebDAV custom headers that may carry tokens) are not stored in plaintext here -- the storage layer encrypts them separately (see RemoteSourceEntity.customHeaders);
 * this hierarchy is only the unified in-memory form.
 */
@Serializable
sealed interface RemoteSourceParams {

    /** Protocol type read-back, keeping kind consistent with [RemoteSource.type]. */
    val kind: RemoteSourceType

    /** SMB2/3 share parameters. */
    @Serializable
    @SerialName("smb")
    data class Smb(
        /** Share name (e.g. `media`); empty means browse the server to list shares. */
        val share: String = "",
        /** Domain / workgroup. */
        val domain: String = "",
    ) : RemoteSourceParams {
        override val kind: RemoteSourceType get() = RemoteSourceType.SMB
    }

    /** WebDAV (HTTP/HTTPS) parameters. */
    @Serializable
    @SerialName("webdav")
    data class WebDav(
        /** Starting path (e.g. `/dav`). */
        val basePath: String = "",
        /** Use HTTPS. */
        val useTls: Boolean = false,
        /** Skip certificate validation for self-signed HTTPS. */
        val allowSelfSignedTls: Boolean = false,
        /** Raw custom request headers (one `Name: value` per line); stripped and separately encrypted by the storage layer on persist. */
        val customHeaders: String = "",
    ) : RemoteSourceParams {
        override val kind: RemoteSourceType get() = RemoteSourceType.WEBDAV
    }

    /** OpenList / Alist v3 (HTTP/HTTPS) parameters. */
    @Serializable
    @SerialName("openlist")
    data class OpenList(
        /** Starting directory path (e.g. `/Movies`); empty means the root. */
        val basePath: String = "",
        /** Use HTTPS. */
        val useTls: Boolean = false,
        /** Skip certificate validation for self-signed HTTPS. */
        val allowSelfSignedTls: Boolean = false,
    ) : RemoteSourceParams {
        override val kind: RemoteSourceType get() = RemoteSourceType.OPENLIST
    }

    companion object {
        /** Default parameters for a new form or protocol switch. */
        fun defaultFor(type: RemoteSourceType): RemoteSourceParams = when (type) {
            RemoteSourceType.SMB -> Smb()
            RemoteSourceType.WEBDAV -> WebDav()
            RemoteSourceType.OPENLIST -> OpenList()
        }
    }
}

/** Conversion between [RemoteSourceParams] and JSON strings. Shared by storage entity codecs and database migrations. */
object RemoteSourceParamsCodec {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(params: RemoteSourceParams): String = json.encodeToString(RemoteSourceParams.serializer(), params)

    /** Returns null when parsing fails (corrupt or legacy content); callers fall back to defaults. */
    fun decode(raw: String): RemoteSourceParams? =
        runCatching { json.decodeFromString(RemoteSourceParams.serializer(), raw) }.getOrNull()
}
