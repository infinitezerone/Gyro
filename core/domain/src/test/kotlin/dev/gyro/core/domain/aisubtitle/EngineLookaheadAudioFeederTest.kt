package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.AudioPcmExtractor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class EngineLookaheadAudioFeederTest {

    @Test
    fun readSegment_delegatesToAudioPcmExtractorWithHeaders() = runBlocking {
        val expected = AudioPcmSegment(
            startMs = 2_000L,
            endMs = 12_000L,
            pcm16 = byteArrayOf(1, 2, 3, 4),
        )
        var capturedUri: String? = null
        var capturedTrack: Int? = null
        var capturedFrom = -1L
        var capturedMaxDuration = -1L
        var capturedHeaders: String? = null

        val fakeExtractor = object : AudioPcmExtractor {
            override suspend fun extractPcm(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
                httpHeadersRaw: String?,
            ): AudioPcmSegment? {
                capturedUri = mediaUri
                capturedTrack = audioTrackIndex
                capturedFrom = fromMs
                capturedMaxDuration = maxDurationMs
                capturedHeaders = httpHeadersRaw
                return expected
            }

            override fun cancelActiveExtraction() = Unit
        }

        val feeder = EngineLookaheadAudioFeeder(
            extractor = fakeExtractor,
            httpHeadersProvider = { "Authorization: Bearer demo" },
        )

        val actual = feeder.readSegment(
            mediaUri = "smb://nas/video.mkv",
            audioTrackIndex = 3,
            fromMs = 2_000L,
            maxDurationMs = 10_000L,
        )

        assertSame(expected, actual)
        assertEquals("smb://nas/video.mkv", capturedUri)
        assertEquals(3, capturedTrack)
        assertEquals(2_000L, capturedFrom)
        assertEquals(10_000L, capturedMaxDuration)
        assertEquals("Authorization: Bearer demo", capturedHeaders)
    }
}
