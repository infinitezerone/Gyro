package dev.gyro.core.common.subtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class VideoFingerprintHasherTest {

    private class MemoryRangeReader(private val data: ByteArray) : VideoFingerprintHasher.ByteRangeReader {
        override val sizeBytes: Long get() = data.size.toLong()
        override fun readRange(offset: Long, length: Int): ByteArray {
            if (offset < 0 || offset >= data.size || length <= 0) return ByteArray(0)
            val end = minOf(data.size, offset.toInt() + length)
            return data.copyOfRange(offset.toInt(), end)
        }
    }

    @Test
    fun computeOpenSubtitlesHash_returnsNullBelow64KbAndMatchesKnownSum() {
        assertNull(VideoFingerprintHasher.computeOpenSubtitlesHash(MemoryRangeReader(ByteArray(1024))))

        val size = 131_072 // 128 KB (distinct head 64 KB + tail 64 KB)
        val data = ByteArray(size)
        // Set first 8 bytes (LE = 1) and last 8 bytes (LE = 2)
        ByteBuffer.wrap(data, 0, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(1L)
        ByteBuffer.wrap(data, size - 8, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(2L)

        val expected = size.toLong() + 1L + 2L
        val hash = VideoFingerprintHasher.computeOpenSubtitlesHash(MemoryRangeReader(data))
        assertEquals("%016x".format(expected), hash)
    }

    @Test
    fun computeThunderCid_matchesSmallAndLargeSha1Layout() {
        val small = ByteArray(1024) { (it % 251).toByte() }
        val expectedSmall = MessageDigest.getInstance("SHA-1")
            .digest(small)
            .joinToString("") { "%02X".format(it) }
        assertEquals(expectedSmall, VideoFingerprintHasher.computeThunderCid(MemoryRangeReader(small)))

        val large = ByteArray(120_000) { (it * 7 % 251).toByte() }
        val digest = MessageDigest.getInstance("SHA-1").apply {
            update(large, 0, 0x5000)
            update(large, large.size / 3, 0x5000)
            update(large, large.size - 0x5000, 0x5000)
        }
        val expectedLarge = digest.digest().joinToString("") { "%02X".format(it) }
        val fp = VideoFingerprintHasher.computeFingerprint(MemoryRangeReader(large))
        assertNotNull(fp)
        assertEquals(large.size.toLong(), fp!!.fileSizeBytes)
        assertEquals(expectedLarge, fp.thunderCid)
        assertNotNull(fp.openSubtitlesHash)
    }
}
