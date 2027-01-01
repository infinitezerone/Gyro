package dev.gyro.core.network

import dev.gyro.core.model.RemoteSource
import java.io.IOException
import java.io.OutputStream

/** One probe result: total size plus an opaque revision token used to detect remote changes. */
data class RemoteRangeProbe(
    val sizeBytes: Long,
    val version: String? = null,
)

/**
 * Downstream output stream write failure (e.g. the player's seek actively closing the local HTTP connection),
 * so upper layers can tell a remote SMB failure from a local client disconnect and avoid wrongly clearing connections and caches.
 */
internal class ClientWriteAbortedException(cause: IOException) : IOException(cause)

/** Upstream HTTP probe or stream read returned a non-2xx status, so the relay can pass the exact error status to mpv. */
internal class UpstreamHttpException(
    val statusCode: Int,
    message: String,
) : IOException(message)

/**
 * Unified interface for local relays to read remote files by offset (currently SMB),
 * so protocols mpv cannot reach directly reuse the same Range relay path and future protocols can plug in.
 */
interface RemoteRangeReader {

    /** Byte size of [path] (relative to the source root); <=0 when unavailable or missing. */
    fun fileSize(source: RemoteSource, path: String): Long

    /**
     * Size and optional revision token (for example an HTTP ETag) for resume bookkeeping.
     * Protocols without a validator use the default: size only, version = null.
     */
    fun probe(source: RemoteSource, path: String): RemoteRangeProbe =
        RemoteRangeProbe(sizeBytes = fileSize(source, path), version = null)

        /**
     * Writes at most [length] bytes of [path] on [source] into [output] starting at [start], returning the actual count.
     * Transport failures throw and are handled uniformly by the relay (connection closed, mpv retries on its own).
     */
    fun streamRange(source: RemoteSource, path: String, start: Long, length: Long, output: OutputStream): Long
}
