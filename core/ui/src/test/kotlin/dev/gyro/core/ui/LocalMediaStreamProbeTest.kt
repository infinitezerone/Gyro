package dev.gyro.core.ui

import dev.gyro.core.model.AudioTrackSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMediaStreamProbeTest {

    @Test
    fun formatChannelLayout_formatsStandardLayouts() {
        assertNull(formatChannelLayout(0))
        assertEquals("1.0", formatChannelLayout(1))
        assertEquals("2.0", formatChannelLayout(2))
        assertEquals("5.1", formatChannelLayout(6))
        assertEquals("7.1", formatChannelLayout(8))
        assertEquals("4ch", formatChannelLayout(4))
    }

    @Test
    fun formatBitrateAndFrameRate_formatHumanReadableValues() {
        assertNull(formatBitrate(0L))
        assertEquals("850 kbps", formatBitrate(850_000L))
        assertEquals("12.5 Mbps", formatBitrate(12_500_000L))

        assertNull(formatFrameRate(null))
        assertNull(formatFrameRate(0f))
        assertEquals("24 fps", formatFrameRate(24.0f))
        assertEquals("23.98 fps", formatFrameRate(23.976f))
    }

    @Test
    fun formatAudioTrackSummary_omitsUndefinedOrInvalidLanguageCodes() {
        val track = AudioTrackSummary(
            codec = "AAC",
            channelCount = 2,
            sampleRateHz = 48_000,
            language = "und",
        )
        assertEquals("AAC · 2.0 · 48 kHz", formatAudioTrackSummary(track))
        assertEquals("AAC · 2.0 · 48 kHz", formatAudioTrackSummary(track.copy(language = "```")))

        val japanese = track.copy(codec = "FLAC", channelCount = 6, sampleRateHz = 44_100, language = "jpn")
        assertEquals("FLAC · 5.1 · 44.1 kHz · JPN", formatAudioTrackSummary(japanese))
    }
}
