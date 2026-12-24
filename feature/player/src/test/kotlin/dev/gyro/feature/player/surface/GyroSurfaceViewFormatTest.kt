package dev.gyro.feature.player.surface

import android.graphics.PixelFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class GyroSurfaceViewFormatTest {

    @Test
    fun `selectInitialSurfaceFormat uses 10-bit RGBA_1010102 on HDR-capable panels`() {
        assertEquals(PixelFormat.RGBA_1010102, selectInitialSurfaceFormat(panelSupportsHdr = true))
    }

    @Test
    fun `selectInitialSurfaceFormat keeps 8-bit RGBA_8888 on SDR-only panels`() {
        assertEquals(PixelFormat.RGBA_8888, selectInitialSurfaceFormat(panelSupportsHdr = false))
    }
}
