package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFontTest {

    @Test
    fun sanitizeSubtitleFontFileName_acceptsValidAndNormalizesPaths() {
        assertEquals("NotoSansCJK.ttc", sanitizeSubtitleFontFileName("NotoSansCJK.ttc"))
        assertEquals("FZZhunYuan.TTF", sanitizeSubtitleFontFileName("/sdcard/Fonts/FZZhunYuan.TTF"))
        assertEquals("SourceHanSans.otf", sanitizeSubtitleFontFileName("C:\\Fonts\\SourceHanSans.otf"))
        assertEquals("方正准圆.ttf", sanitizeSubtitleFontFileName("方正准圆.ttf"))
        assertEquals("Custom.OTC", sanitizeSubtitleFontFileName("Custom.OTC"))
    }

    @Test
    fun sanitizeSubtitleFontFileName_rejectsInvalidOrUnsupported() {
        assertNull(sanitizeSubtitleFontFileName(null))
        assertNull(sanitizeSubtitleFontFileName(""))
        assertNull(sanitizeSubtitleFontFileName("   "))
        assertNull(sanitizeSubtitleFontFileName("."))
        assertNull(sanitizeSubtitleFontFileName(".."))
        assertNull(sanitizeSubtitleFontFileName("../evil.srt"))
        assertNull(sanitizeSubtitleFontFileName(".ttf"))
        assertNull(sanitizeSubtitleFontFileName("   .otf"))
        assertNull(sanitizeSubtitleFontFileName("bad\u0000font.ttf"))
        assertNull(sanitizeSubtitleFontFileName("subtitle.ass"))
        assertNull(sanitizeSubtitleFontFileName("font.woff2"))
    }

    @Test
    fun isSupportedSubtitleFontFileName_matchesSanitization() {
        assertTrue(isSupportedSubtitleFontFileName("Arial.ttf"))
        assertFalse(isSupportedSubtitleFontFileName("README.txt"))
    }

    @Test
    fun hasValidFontHeader_acceptsAllSupportedSfntSignatures() {
        val signatures = listOf(
            byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x00), // TrueType
            "OTTO\u0000".encodeToByteArray(),          // OpenType CFF
            "ttcf\u0000".encodeToByteArray(),          // Font Collection
            "true\u0000".encodeToByteArray(),          // Apple TrueType
            "typ1\u0000".encodeToByteArray(),          // PostScript SFNT
        )
        signatures.forEach { bytes ->
            assertTrue(hasValidFontHeader(bytes, bytes.size))
        }
    }

    @Test
    fun hasValidFontHeader_rejectsShortOrInvalidHeaders() {
        assertFalse(hasValidFontHeader(byteArrayOf(0x00, 0x01, 0x00), 3))
        assertFalse(hasValidFontHeader(byteArrayOf(0x00, 0x01, 0x00, 0x00), 3))
        assertFalse(hasValidFontHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04), 4)) // ZIP
        assertFalse(hasValidFontHeader("[Script Info]".encodeToByteArray(), 13))
    }

    @Test
    fun subtitleFontDisplayName_dropsExtensionOnly() {
        assertEquals("Arial", subtitleFontDisplayName("Arial.ttf"))
        assertEquals("方正准圆", subtitleFontDisplayName("方正准圆.ttf"))
        assertEquals("a.b", subtitleFontDisplayName("a.b.otf"))
        assertEquals("noext", subtitleFontDisplayName("noext"))
    }

    @Test
    fun subtitleFontFormat_upperCasesSupportedExtensions() {
        assertEquals("TTF", subtitleFontFormat("Arial.ttf"))
        assertEquals("OTF", subtitleFontFormat("STIXGeneral.otf"))
        assertEquals("TTC", subtitleFontFormat("NotoSansCJK.ttc"))
        assertEquals("", subtitleFontFormat("noext"))
    }
}
