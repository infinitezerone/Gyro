package dev.gyro.core.ui

import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMediaStreamProbeTest {

    @Test
    fun formatMimeToCodecName_mapsCommonVideoAndAudioCodecs() {
        assertEquals("H.264", formatMimeToCodecName("video/avc"))
        assertEquals("HEVC", formatMimeToCodecName("video/hevc"))
        assertEquals("AV1", formatMimeToCodecName("video/av01"))
        assertEquals("VP9", formatMimeToCodecName("video/x-vnd.on2.vp9"))
        assertEquals("Dolby Vision", formatMimeToCodecName("video/dolby-vision"))
        assertEquals("AAC", formatMimeToCodecName("audio/mp4a-latm"))
        assertEquals("E-AC-3", formatMimeToCodecName("audio/eac3"))
        assertEquals("Opus", formatMimeToCodecName("audio/opus"))
        assertNull(formatMimeToCodecName(null))
        assertNull(formatMimeToCodecName(""))
    }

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
    fun formatVideoCodecName_mapsDolbyVisionProfilesToBaseCodec() {
        assertEquals(
            "HEVC",
            formatVideoCodecName("video/dolby-vision", MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheSt),
        )
        assertEquals(
            "HEVC",
            formatVideoCodecName("video/dolby-vision", null),
        )
        assertEquals(
            "H.264",
            formatVideoCodecName("video/dolby-vision", MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvavSe),
        )
        assertEquals(
            "AV1",
            formatVideoCodecName("video/dolby-vision", 0x400),
        )
        assertEquals("HEVC", formatVideoCodecName("video/hevc", null))
    }

    @Test
    fun formatHdrTransfer_identifiesHdr10HlgAndDolbyVision() {
        assertEquals("Dolby Vision · HDR10", formatHdrTransfer(MediaFormat.COLOR_TRANSFER_ST2084, "video/dolby-vision"))
        assertEquals("Dolby Vision · HLG", formatHdrTransfer(MediaFormat.COLOR_TRANSFER_HLG, "video/dolby-vision"))
        assertEquals("Dolby Vision", formatHdrTransfer(null, "video/dolby-vision"))
        assertEquals("HDR10+", formatHdrTransfer(MediaFormat.COLOR_TRANSFER_ST2084, "video/hevc", hasHdr10Plus = true))
        assertEquals("HDR10", formatHdrTransfer(MediaFormat.COLOR_TRANSFER_ST2084, "video/hevc"))
        assertEquals("HLG", formatHdrTransfer(MediaFormat.COLOR_TRANSFER_HLG, "video/hevc"))
        assertNull(formatHdrTransfer(null, "video/avc"))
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
