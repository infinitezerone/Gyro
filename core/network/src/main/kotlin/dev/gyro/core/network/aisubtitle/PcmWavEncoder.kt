package dev.gyro.core.network.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wraps a 16-bit PCM audio slice in a standard 44-byte RIFF/WAVE header plus PCM payload,
 * ready for multipart upload endpoints such as OpenAI `/v1/audio/transcriptions`.
 */
object PcmWavEncoder {

    private const val HEADER_SIZE_BYTES = 44
    private const val PCM_FORMAT_INT16 = 1.toShort()
    private const val BITS_PER_SAMPLE = 16.toShort()
    private const val FMT_CHUNK_SIZE = 16
    private const val RIFF_CHUNK_BASE_SIZE = 36

    fun encode(segment: AudioPcmSegment): ByteArray {
        val sampleRate = segment.sampleRateHz.coerceAtLeast(1)
        val channels = segment.channels.coerceAtLeast(1)
        val dataSize = segment.pcm16.size
        val byteRate = sampleRate * channels * 2
        val blockAlign = (channels * 2).toShort()

        val buffer = ByteBuffer
            .allocate(HEADER_SIZE_BYTES + dataSize)
            .order(ByteOrder.LITTLE_ENDIAN)

        // RIFF chunk descriptor
        buffer.put('R'.code.toByte())
        buffer.put('I'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.putInt(RIFF_CHUNK_BASE_SIZE + dataSize)
        buffer.put('W'.code.toByte())
        buffer.put('A'.code.toByte())
        buffer.put('V'.code.toByte())
        buffer.put('E'.code.toByte())

        // fmt sub-chunk
        buffer.put('f'.code.toByte())
        buffer.put('m'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put(' '.code.toByte())
        buffer.putInt(FMT_CHUNK_SIZE)
        buffer.putShort(PCM_FORMAT_INT16)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign)
        buffer.putShort(BITS_PER_SAMPLE)

        // data sub-chunk
        buffer.put('d'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.putInt(dataSize)
        buffer.put(segment.pcm16)

        return buffer.array()
    }
}
