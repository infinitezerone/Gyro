package dev.gyro.core.data.download

import kotlinx.coroutines.flow.Flow

/**
 * Size plus an opaque remote-revision token (for example an HTTP ETag); version may be null.
 * [suggestedFileName] and [suggestedExtension] may be filled from response headers (for example
 * Content-Disposition / Content-Type) so direct links without a usable URL path can still be saved
 * with a meaningful name and container extension.
 */
data class RangeReaderSnapshot(
    val totalBytes: Long,
    val version: String? = null,
    val suggestedFileName: String? = null,
    val suggestedExtension: String? = null,
    val supportsRanges: Boolean = false,
)

/**
 * Pull-style, transport-agnostic input for the offline-download engine.
 *
 * The engine only knows "offset + length -> a stream of bytes". HTTP (WebDAV/OpenList) and SMB
 * adapters own their HTTP calls, authentication and blocking behavior. Bytes arrive as a cold
 * [Flow] of chunks: cancellation and pause are regular coroutine cancellation checked between
 * chunks, so the engine never sees an OkHttp Call (or any protocol-specific type).
 */
interface DownloadRangeReader {

    /** Probes the current remote file; used to detect size/revision changes before resuming. */
    suspend fun snapshot(): RangeReaderSnapshot

    /**
     * Cold stream of up to [length] bytes starting at [offset] (pass [Long.MAX_VALUE] for "to
     * EOF"). The flow ends at EOF, at [length] bytes, or when cancelled.
     */
    fun read(offset: Long, length: Long): Flow<ByteArray>

    /**
     * Bounded range read used by multi-part parallel downloads; HTTP implementations send
     * `Range: bytes=offset-(offset+length-1)` so servers stop at the chunk boundary.
     */
    fun readBounded(offset: Long, length: Long): Flow<ByteArray> = read(offset, length)
}

/** Resolves a download source reference into a fresh reader for one download attempt. */
interface DownloadRangeReaderFactory {
    /** Configured remote source: the URL is resolved freshly on every call. */
    suspend fun open(sourceId: String, path: String): DownloadRangeReader

    /** Direct HTTP(S) URL (M3U entry): the URL itself is the persisted source of truth. */
    suspend fun openUrl(url: String, headers: Map<String, String>): DownloadRangeReader
}
