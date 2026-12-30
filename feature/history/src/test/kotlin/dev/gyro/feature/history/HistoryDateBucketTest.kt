package dev.gyro.feature.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryDateBucketTest {

    @Test
    fun formatResolutionLabel_handlesLandscapePortraitUltrawideAndUnknown() {
        assertEquals("4K", formatResolutionLabel(3840, 2160))
        assertEquals("4K", formatResolutionLabel(3840, 1600))
        assertEquals("1440p", formatResolutionLabel(2560, 1440))
        assertEquals("1080p", formatResolutionLabel(2560, 1080))
        assertEquals("1080p", formatResolutionLabel(1920, 1080))
        assertEquals("1080p", formatResolutionLabel(1920, 800))
        assertEquals("1080p", formatResolutionLabel(1080, 1920))
        assertEquals("720p", formatResolutionLabel(1280, 720))
        assertEquals("720p", formatResolutionLabel(1280, 534))
        assertEquals("480p", formatResolutionLabel(640, 480))
        assertNull(formatResolutionLabel(0, 0))
    }
}
