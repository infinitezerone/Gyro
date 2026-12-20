package dev.gyro.core.data.download

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.RemoteRangeReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * Adapts the existing push-style [RemoteRangeReader] (shared with the playback relay) to the
 * download engine's pull-style [DownloadRangeReader].
 *
 * Each upstream call asks for at most [RANGE_CHUNK_BYTES]; after it returns the flow emission
 * gives coroutine cancellation a chance to run. Consequently HTTP, WebDAV, OpenList and SMB all
 * get the same cancellation behavior without the engine knowing their transport details.
 */
internal class RemoteRangeReaderDownloadAdapter(
    private val remoteReader: RemoteRangeReader,
    private val source: RemoteSource,
    private val path: String,
    private val ioDispatcher: CoroutineDispatcher,
) : DownloadRangeReader {

    override suspend fun snapshot(): RangeReaderSnapshot = withContext(ioDispatcher) {
        val probe = remoteReader.probe(source, path)
        RangeReaderSnapshot(totalBytes = probe.sizeBytes, version = probe.version)
    }

    override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
        var position = offset
        var remaining = length
        while (remaining > 0L) {
            currentCoroutineContext().ensureActive()
            val want = minOf(remaining, RANGE_CHUNK_BYTES)
            val chunk = withContext(ioDispatcher) {
                val out = ByteArrayOutputStream(want.toInt())
                val got = remoteReader.streamRange(source, path, position, want, out)
                if (got < 0L) throw IOException("Range reader returned a negative byte count")
                out.toByteArray()
            }
            if (chunk.isEmpty()) break
            emit(chunk)
            position += chunk.size
            remaining -= chunk.size
            if (chunk.size < want) break
        }
    }

    companion object {
        const val RANGE_CHUNK_BYTES = 256L * 1024L
    }
}

