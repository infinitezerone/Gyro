package dev.gyro.feature.player.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Axis arbitration is the only thing deciding whether a swipe seeks, changes the volume, or hands
 * the gesture to the feed pager. These cases pin down the three-way outcome: horizontal, vertical,
 * and "still undecided" — the last one matters as much as the other two, because an undecided move
 * must postpone the decision rather than burn it.
 */
class DragAxisResolverTest {

    /** 8dp on a 3x device; the commit gate for a seek is 1.2 of these. */
    private val slop = 8f

    private fun axis(dx: Float, dy: Float, seekEnabled: Boolean = true) =
        resolveDragAxis(dx = dx, dy = dy, touchSlop = slop, seekEnabled = seekEnabled)

    @Test
    fun clearlyHorizontal_seeks() {
        assertEquals(DragAxis.HORIZONTAL, axis(200f, 0f))
        assertEquals(DragAxis.HORIZONTAL, axis(100f, 80f))
    }

    @Test
    fun horizontalIsSymmetric() {
        assertEquals(DragAxis.HORIZONTAL, axis(-200f, 0f))
        assertEquals(DragAxis.VERTICAL, axis(0f, -200f))
    }

    @Test
    fun clearlyVertical_takesTheVerticalHandlers() {
        assertEquals(DragAxis.VERTICAL, axis(0f, 200f))
        assertEquals(DragAxis.VERTICAL, axis(100f, 160f))
    }

    @Test
    fun fourtyFiveDegrees_staysUndecided() {
        // The case that used to kill a whole swipe: equal travel on both axes wins neither test.
        assertNull(axis(100f, 100f))
    }

    @Test
    fun nearDiagonalDeadBand_staysUndecided() {
        // Ratios between 1/1.5 and 1.1 commit to nothing; the caller re-asks next event.
        assertNull(axis(105f, 100f)) // 1.05x horizontal
        assertNull(axis(100f, 140f)) // 1.40x vertical
        assertNull(axis(100f, 150f)) // exactly 1.5x vertical: strict, so still undecided
    }

    @Test
    fun justAboveHorizontalDominance_seeks() {
        assertEquals(DragAxis.HORIZONTAL, axis(115f, 100f)) // 1.15x
    }

    @Test
    fun horizontalNeedsMoreThanThePlainSlop() {
        // 9px of lateral travel is past touch slop but under the 1.2x commit gate: a deliberate
        // vertical swipe that wobbles sideways must not open a seek HUD.
        assertNull(axis(9f, 0f))
        assertEquals(DragAxis.HORIZONTAL, axis(10f, 0f))
    }

    @Test
    fun verticalCommitsAtExactlyOneSlop() {
        assertEquals(DragAxis.VERTICAL, axis(0f, slop))
        assertNull(axis(0f, slop - 0.1f))
    }

    @Test
    fun disabledSeek_neverCommitsHorizontal() {
        assertNull(axis(400f, 0f, seekEnabled = false))
    }

    @Test
    fun nonFiniteMovement_staysUndecided() {
        assertNull(axis(Float.NaN, 0f))
        assertNull(axis(0f, Float.NaN))
    }
}

/**
 * The side of the screen picks brightness or volume, but a disabled side must stay dead instead of
 * silently doing the other one — that would make the two halves disagree about the same swipe.
 */
class VerticalDragModeResolverTest {

    private fun mode(
        isLeft: Boolean,
        swap: Boolean = false,
        brightness: Boolean = true,
        volume: Boolean = true,
    ) = resolveVerticalDragMode(
        isLeftSide = isLeft,
        swapVolumeAndBrightness = swap,
        brightnessEnabled = brightness,
        volumeEnabled = volume,
    )

    @Test
    fun leftSide_isBrightnessByDefault() {
        assertEquals(DragMode.VERTICAL_BRIGHTNESS, mode(isLeft = true))
    }

    @Test
    fun rightSide_isVolumeByDefault() {
        assertEquals(DragMode.VERTICAL_VOLUME, mode(isLeft = false))
    }

    @Test
    fun swapping_flipsBothSides() {
        assertEquals(DragMode.VERTICAL_VOLUME, mode(isLeft = true, swap = true))
        assertEquals(DragMode.VERTICAL_BRIGHTNESS, mode(isLeft = false, swap = true))
    }

    @Test
    fun disabledSide_doesNotFallBackToTheOtherHandler() {
        assertNull(mode(isLeft = true, brightness = false))
        assertNull(mode(isLeft = false, volume = false))
    }
}
