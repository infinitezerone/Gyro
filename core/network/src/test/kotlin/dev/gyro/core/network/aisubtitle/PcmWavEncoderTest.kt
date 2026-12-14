package dev.gyro.core.network.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmWavEncoderTest {

    @Test
    fun encode_writesValid44ByteRiffWaveHeaderAndPayload() {
        val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        val segment = AudioPcmSegment(
            startMs = 1_000L,
            endMs = 1_500L,
            sampleRateHz = 16_000,
            channels = 1,
            pcm16 = pcm,
        )

        val wav = PcmWavEncoder.encode(segment)
        assertEquals(44 + pcm.size, wav.size)

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + pcm.size, buf.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buf.getInt(16))
        assertEquals(1.toShort(), buf.getShort(20)) // PCM
        assertEquals(1.toShort(), buf.getShort(22)) // mono
        assertEquals(16_000, buf.getInt(24))
        assertEquals(32_000, buf.getInt(28)) // byteRate = 16000 * 1 * 2
        assertEquals(2.toShort(), buf.getShort(32)) // blockAlign = 1 * 2
        assertEquals(16.toShort(), buf.getShort(34)) // bitsPerSample
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(pcm.size, buf.getInt(40))

        val payload = wav.copyOfRange(44, wav.size)
        assertArrayEquals(pcm, payload)
    }
}
