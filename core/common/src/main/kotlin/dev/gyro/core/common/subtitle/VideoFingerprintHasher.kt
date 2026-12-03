package dev.gyro.core.common.subtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale

/**
 * Computes video file fingerprints for subtitle lookup without reading the entire file:
 * - **OpenSubtitles MovieHash**: 64-bit little-endian checksum over head 64 KB + tail 64 KB + byte size.
 * - **Thunder (Xunlei) CID**: SHA-1 over head/middle/tail 20 KB slices (or full file when < 60 KB).
 */
object VideoFingerprintHasher {

    private const val OS_CHUNK_BYTES = 65_536
    private const val THUNDER_SLICE_BYTES = 0x5000 // 20 KB
    private const val THUNDER_SMALL_FILE_THRESHOLD = 0xF000L // 60 KB

    interface ByteRangeReader {
        val sizeBytes: Long
        fun readRange(offset: Long, length: Int): ByteArray
    }

    class FileChannelReader(
        private val channel: FileChannel,
        override val sizeBytes: Long = channel.size(),
    ) : ByteRangeReader {
        override fun readRange(offset: Long, length: Int): ByteArray {
            if (length <= 0 || offset < 0 || offset >= sizeBytes) return ByteArray(0)
            val toRead = minOf(length.toLong(), sizeBytes - offset).toInt()
            val buffer = ByteBuffer.allocate(toRead)
            var pos = offset
            while (buffer.hasRemaining()) {
                val read = channel.read(buffer, pos)
                if (read <= 0) break
                pos += read
            }
            return if (buffer.position() == toRead) {
                buffer.array()
            } else {
                buffer.array().copyOf(buffer.position())
            }
        }
    }

    data class FingerprintResult(
        val fileSizeBytes: Long,
        val openSubtitlesHash: String? = null,
        val thunderCid: String? = null,
    )

    fun computeFingerprint(reader: ByteRangeReader): FingerprintResult? {
        val size = reader.sizeBytes
        if (size <= 0L) return null
        val osHash = computeOpenSubtitlesHash(reader)
        val cid = computeThunderCid(reader)
        if (osHash == null && cid == null) return null
        return FingerprintResult(
            fileSizeBytes = size,
            openSubtitlesHash = osHash,
            thunderCid = cid,
        )
    }

    fun computeOpenSubtitlesHash(reader: ByteRangeReader): String? {
        val size = reader.sizeBytes
        if (size < OS_CHUNK_BYTES) return null

        val head = reader.readRange(0L, OS_CHUNK_BYTES)
        val tailOffset = size - OS_CHUNK_BYTES
        val tail = reader.readRange(tailOffset, OS_CHUNK_BYTES)
        if (head.size < OS_CHUNK_BYTES || tail.size < OS_CHUNK_BYTES) return null

        var hash = size
        hash += sumLittleEndian64(head)
        hash += sumLittleEndian64(tail)
        return String.format(Locale.US, "%016x", hash)
    }

    fun computeThunderCid(reader: ByteRangeReader): String? {
        val size = reader.sizeBytes
        if (size <= 0L) return null

        val digest = MessageDigest.getInstance("SHA-1")
        if (size < THUNDER_SMALL_FILE_THRESHOLD) {
            val all = reader.readRange(0L, size.toInt())
            if (all.size.toLong() != size) return null
            digest.update(all)
        } else {
            val head = reader.readRange(0L, THUNDER_SLICE_BYTES)
            val midOffset = size / 3L
            val mid = reader.readRange(midOffset, THUNDER_SLICE_BYTES)
            val tailOffset = size - THUNDER_SLICE_BYTES
            val tail = reader.readRange(tailOffset, THUNDER_SLICE_BYTES)
            if (head.size < THUNDER_SLICE_BYTES ||
                mid.size < THUNDER_SLICE_BYTES ||
                tail.size < THUNDER_SLICE_BYTES
            ) {
                return null
            }
            digest.update(head)
            digest.update(mid)
            digest.update(tail)
        }
        return digest.digest().joinToString("") { byte ->
            String.format(Locale.US, "%02X", byte)
        }
    }

    private fun sumLittleEndian64(bytes: ByteArray): Long {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0L
        while (buf.remaining() >= Long.SIZE_BYTES) {
            sum += buf.long
        }
        return sum
    }
}
