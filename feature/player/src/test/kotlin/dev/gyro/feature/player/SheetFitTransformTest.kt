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

    @Test
    fun sheetAlignedCenterY_preservesRestingCenterBeforeSheetTouchesVideoBottom() {
        val centerY = computeSheetAlignedCenterY(
            availableHeightPx = 1900f,
            contentHeightPx = 608f,
            restingCenterY = 1363f,
        )
        assertEquals(1363f, centerY, 0.01f)
    }

    @Test
    fun sheetAlignedCenterY_pinsVideoBottomFlushWithSheetTop() {
        val availableH = 1036f
        val contentH = 608f
        val centerY = computeSheetAlignedCenterY(
            availableHeightPx = availableH,
            contentHeightPx = contentH,
            restingCenterY = 1363f,
        )
        assertEquals(availableH - contentH / 2f, centerY, 0.01f)
        assertEquals(availableH, centerY + contentH / 2f, 0.01f)
    }

    @Test
    fun sheetAlignedCenterY_centersContentFillingAvailableHeight() {
        val availableH = 1036f
        val centerY = computeSheetAlignedCenterY(
            availableHeightPx = availableH,
            contentHeightPx = 1920f,
            restingCenterY = 1363f,
        )
        assertEquals(availableH / 2f, centerY, 0.01f)
    }

    @Test
    fun sheetSyncedCenterY_interpolatesProportionallyFromFirstFrameToFlushOpen() {
        val restingCenterY = 1363f
        val openAvailableH = 1036f
        val contentH = 608f
        val openTargetCenterY = openAvailableH - contentH / 2f // 732f

        val halfCenterY = computeSheetSyncedCenterY(
            currentAvailableHeightPx = 1881f,
            openAvailableHeightPx = openAvailableH,
            currentContentHeightPx = contentH,
            openContentHeightPx = contentH,
            restingCenterY = restingCenterY,
            openProgress = 0.5f,
        )
        assertEquals((restingCenterY + openTargetCenterY) / 2f, halfCenterY, 0.01f)

        val closedCenterY = computeSheetSyncedCenterY(
            currentAvailableHeightPx = 2726f,
            openAvailableHeightPx = openAvailableH,
            currentContentHeightPx = contentH,
            openContentHeightPx = contentH,
            restingCenterY = restingCenterY,
            openProgress = 0f,
        )
        assertEquals(restingCenterY, closedCenterY, 0.01f)

        val openCenterY = computeSheetSyncedCenterY(
            currentAvailableHeightPx = openAvailableH,
            openAvailableHeightPx = openAvailableH,
            currentContentHeightPx = contentH,
            openContentHeightPx = contentH,
            restingCenterY = restingCenterY,
            openProgress = 1f,
        )
        assertEquals(openTargetCenterY, openCenterY, 0.01f)
    }

    @Test
    fun sheetSyncedCenterY_keepsTallPortraitVideoFillingAvailableArea() {
        val halfCenterY = computeSheetSyncedCenterY(
            currentAvailableHeightPx = 1881f,
            openAvailableHeightPx = 1036f,
            currentContentHeightPx = 1881f,
            openContentHeightPx = 1036f,
            restingCenterY = 1363f,
            openProgress = 0.5f,
        )
        assertEquals(1881f / 2f, halfCenterY, 0.01f)
    }
}
