package dev.gyro.core.model

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Construction and parsing of in-app remote playback URIs.
 *
 * Shaped like `gyrodav://<sourceId>/<encoded/path>` and `gyrosmb://<sourceId>/<encoded/path>`:
 * - [RemoteSource.id] references the source config indirectly, so credentials never enter a URI;
 * - path is the canonical path relative to the source root, URL-encoded per segment;
 * - this URI is a stable primary key for playback_history: changing a NAS IP only edits the source config, so resume is unaffected.
 */
object RemoteUri {

    const val SCHEME_WEBDAV = "gyrodav"
    const val SCHEME_SMB = "gyrosmb"
    const val SCHEME_OPENLIST = "gyroopenlist"

        /**
     * The single mapping from scheme (without `://`) to source type. Every caller asking 'is this a remote playback URI' should go
     * through [isRemoteUri] / [type] instead of hardcoding scheme prefixes.
     */
    private val TYPE_BY_SCHEME: Map<String, RemoteSourceType> =
        RemoteSourceType.entries.associateBy { it.uriScheme }

    fun build(type: RemoteSourceType, sourceId: String, path: String): String {
        val scheme = type.uriScheme
        val encodedPath = path.trim('/')
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment -> URLEncoder.encode(segment, "UTF-8") }
        return if (encodedPath.isEmpty()) {
            "$scheme://$sourceId"
        } else {
            "$scheme://$sourceId/$encodedPath"
        }
    }

    fun isRemoteUri(uriString: String): Boolean = typeOf(uriString) != null

    fun type(uriString: String): RemoteSourceType? = typeOf(uriString)

    fun sourceId(uriString: String): String? = parts(uriString)?.first

    /** Decoded canonical path (starting with `/`); the root returns an empty string. */
    fun path(uriString: String): String? = parts(uriString)?.second

    /** Returns the parent directory path (starting with `/`) of the remote file; `null` at the root or for a non-remote URI. */
    fun parentPath(uriString: String): String? {
        val current = path(uriString)?.trimEnd('/') ?: return null
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
        return parent.takeIf { it.isNotBlank() }
    }

    /** Generates a stable 64-bit FNV-1a identity from source id and path, avoiding 32-bit `hashCode()` collisions. */
    fun stableItemId(sourceId: String, path: String): Long {
        var hash = 0xcbf29ce484222325uL
        val key = "$sourceId:$path"
        for (i in key.indices) {
            hash = hash xor key[i].code.toULong()
            hash *= 0x100000001b3uL
        }
        return hash.toLong()
    }

    private fun typeOf(uriString: String): RemoteSourceType? {
        val separator = uriString.indexOf("://")
        if (separator <= 0) return null
        return TYPE_BY_SCHEME[uriString.substring(0, separator).lowercase()]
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
            .joinToString("/") { segment -> URLDecoder.decode(segment, "UTF-8") }
        return sourceId to "/$decoded".let { if (decoded.isEmpty()) "" else it }
    }
}

/** The scheme this protocol uses in in-app playback URIs (without `://`). */
val RemoteSourceType.uriScheme: String
    get() = when (this) {
        RemoteSourceType.WEBDAV -> RemoteUri.SCHEME_WEBDAV
        RemoteSourceType.SMB -> RemoteUri.SCHEME_SMB
        RemoteSourceType.OPENLIST -> RemoteUri.SCHEME_OPENLIST
    }

/** Playback URI prefix for this protocol (e.g. `gyrosmb://`). */
val RemoteSourceType.uriPrefix: String
    get() = "$uriScheme://"
