package dev.gyro.core.data.media

import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMediaStreamProberTest {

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
}
