package dev.gyro.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetFitTransformTest {

    private val screen = 2726
    private val sheet = 1226f

    @Test
    fun inactive_returnsFullScreenHeight() {
        assertEquals(screen, computeSheetAvailableHeightPx(screen, sheet, active = false))
    }

    @Test
    fun unmeasuredSheet_returnsFullScreenHeight() {
        assertEquals(screen, computeSheetAvailableHeightPx(screen, 0f, active = true))
    }

    @Test
    fun activeSheet_fillsRemainingHeightAboveSheet() {
        assertEquals(1500, computeSheetAvailableHeightPx(screen, sheet, active = true))
    }

    @Test
    fun degenerateSheetHeight_clampsToMinimumRatio() {
        val height = computeSheetAvailableHeightPx(screen, screen.toFloat(), active = true)
        assertTrue(height >= (screen * 0.2f).toInt())
    }

    @Test
    fun zeroScreenHeight_returnsZero() {
        assertEquals(0, computeSheetAvailableHeightPx(0, sheet, active = true))
    }
}
