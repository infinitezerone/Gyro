package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AiSubtitleModelsTest {

    @Test
    fun audioPcmSegment_usesContentBasedEqualityForPcmBytes() {
        val a = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2, 3))
        val b = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2, 3))
        val c = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2, 4))

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }

    @Test
    fun srtFormatter_formatsBilingualCommittedCuesAndSkipsProvisionalOrBlank() {
        val cues = listOf(
            LiveSubtitleCue(
                startMs = 65_500L,
                endMs = 68_250L,
                originalText = "Hello world",
                translatedText = "你好，世界",
            ),
            LiveSubtitleCue(
                startMs = 5_000L,
                endMs = 6_500L,
                originalText = "Provisional draft",
                isProvisional = true,
            ),
            LiveSubtitleCue(
                startMs = 1_000L,
                endMs = 3_000L,
                originalText = "First line",
            ),
            LiveSubtitleCue(
                startMs = 10_000L,
                endMs = 12_000L,
                originalText = "   ",
            ),
        )

        val expectedBilingual = buildString {
            append("1\n00:00:01,000 --> 00:00:03,000\nFirst line\n\n")
            append("2\n00:01:05,500 --> 00:01:08,250\n你好，世界\nHello world\n\n")
        }
        assertEquals(expectedBilingual, SrtFormatter.format(cues, bilingual = true))

        val expectedMonolingual = buildString {
            append("1\n00:00:01,000 --> 00:00:03,000\nFirst line\n\n")
            append("2\n00:01:05,500 --> 00:01:08,250\n你好，世界\n\n")
        }
        assertEquals(expectedMonolingual, SrtFormatter.format(cues, bilingual = false))
    }
}
