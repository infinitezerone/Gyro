package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResolutionLabelFormatterTest {

    @Test
    fun formatResolutionLabel_handlesLandscapePortraitUltrawideAndUnknown() {
        assertEquals("4K", formatResolutionLabel(3840, 2160))
        assertEquals("4K", formatResolutionLabel(3840, 1600))
        assertEquals("2K", formatResolutionLabel(2560, 1440))
        assertEquals("1080p", formatResolutionLabel(2560, 1080))
        assertEquals("1080p", formatResolutionLabel(1920, 1080))
        assertEquals("1080p", formatResolutionLabel(1920, 800))
        assertEquals("1080p", formatResolutionLabel(1080, 1920))
        assertEquals("720p", formatResolutionLabel(1280, 720))
        assertEquals("720p", formatResolutionLabel(1280, 534))
        assertEquals("480p", formatResolutionLabel(640, 480))
        assertNull(formatResolutionLabel(0, 0))
    }

    @Test
    fun formatResolutionLabel_handlesUppercaseBadgeAndSingleDimensions() {
        assertEquals("4K", formatResolutionLabel(4096, 2160, uppercaseP = true))
        assertEquals("2K", formatResolutionLabel(2560, 1440, uppercaseP = true))
        assertEquals("1080P", formatResolutionLabel(1920, 1080, uppercaseP = true))
        assertEquals("720P", formatResolutionLabel(1280, 720, uppercaseP = true))
        assertEquals("480P", formatResolutionLabel(640, 480, uppercaseP = true))
        assertEquals("1080p", formatResolutionLabel(width = 1920, height = 0))
        assertEquals("720p", formatResolutionLabel(width = 0, height = 720))
        assertNull(formatResolutionLabel(width = 640, height = 0))
    }

    @Test
    fun formatResolutionLabel_parsesStringSpecs() {
        assertEquals("4K", formatResolutionLabel("3840x2160"))
        assertEquals("2K", formatResolutionLabel("2560x1440"))
        assertEquals("1080p", formatResolutionLabel("1920x1080"))
        assertEquals("720p", formatResolutionLabel("720x1280"))
        assertEquals("480p", formatResolutionLabel("854x480"))
        assertEquals("1080p", formatResolutionLabel("1080p"))
        assertNull(formatResolutionLabel(null))
        assertNull(formatResolutionLabel("  "))
        assertNull(formatResolutionLabel("auto"))
    }
}
