package dev.gyro.core.data.download

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteRangeProbe
import dev.gyro.core.network.RemoteRangeReader
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRangeReaderDownloadAdapterTest {

    private val content = ByteArray(700_000) { (it % 251).toByte() }
    private val source = RemoteSource(
        id = "src",
        type = RemoteSourceType.WEBDAV,
        name = "Source",
        host = "example.test",
        port = 80,
    )

    private class FakeRemoteRangeReader(private val content: ByteArray) : RemoteRangeReader {
        val requests = mutableListOf<Pair<Long, Long>>()

        override fun fileSize(source: RemoteSource, path: String): Long = content.size.toLong()

        override fun probe(source: RemoteSource, path: String): RemoteRangeProbe =
            RemoteRangeProbe(content.size.toLong(), version = "etag-1")

        override fun streamRange(
            source: RemoteSource,
            path: String,
            start: Long,
            length: Long,
            output: OutputStream,
        ): Long {
            requests += start to length
            val from = start.coerceIn(0, content.size.toLong()).toInt()
            val to = minOf(start + length, content.size.toLong()).toInt()
            if (from >= to) return 0L
            output.write(content, from, to - from)
            return (to - from).toLong()
        }
    }

    private fun adapter(reader: RemoteRangeReader) = RemoteRangeReaderDownloadAdapter(
        remoteReader = reader,
        source = source,
        path = "/video.mkv",
        ioDispatcher = Dispatchers.IO,
    )

    @Test
    fun snapshot_returnsSizeAndVersionFromProbe() = runBlocking {
        val snapshot = adapter(FakeRemoteRangeReader(content)).snapshot()
        assertEquals(content.size.toLong(), snapshot.totalBytes)
        assertEquals("etag-1", snapshot.version)
    }

    @Test
    fun read_yieldsTheWholeFileInBoundedChunksFromSequentialOffsets() = runBlocking {
        val remote = FakeRemoteRangeReader(content)
        val chunks = adapter(remote).read(0L, content.size.toLong()).toList()

        assertArrayEquals(content, chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk })
        assertTrue(chunks.size > 1)
        assertEquals(RemoteRangeReaderDownloadAdapter.RANGE_CHUNK_BYTES, chunks.first().size.toLong())
        var expectedStart = 0L
        for ((start, length) in remote.requests) {
            assertEquals(expectedStart, start)
            assertTrue(length in 1..RemoteRangeReaderDownloadAdapter.RANGE_CHUNK_BYTES)
            expectedStart += length
        }
        assertEquals(content.size.toLong(), expectedStart)
    }

    @Test
    fun read_honoursOffsetAndLengthWindow() = runBlocking {
        val remote = FakeRemoteRangeReader(content)
        val chunks = adapter(remote).read(123L, 456L).toList()
        val bytes = chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        assertArrayEquals(content.copyOfRange(123, 579), bytes)
        assertEquals(listOf(123L to 456L), remote.requests)
    }

    @Test
    fun cancellingTheFlow_stopsBeforeRequestingAnotherChunk() = runBlocking {
        val remote = FakeRemoteRangeReader(content)
        val first = adapter(remote).read(0L, content.size.toLong()).take(1).toList()
        assertEquals(1, first.size)
        assertEquals(1, remote.requests.size)
    }
}

