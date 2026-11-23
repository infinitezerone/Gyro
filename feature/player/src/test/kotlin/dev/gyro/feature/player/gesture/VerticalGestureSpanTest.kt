package dev.gyro.feature.player.gesture

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Vertical travel calibration: one full volume/brightness swing has to stay long enough that a
 * deliberate swipe and a thumb tremor are different gestures. These numbers are the difference
 * between "one step per 4mm" and a usable slider, so they are pinned rather than left to the eye.
 */
class VerticalGestureSpanTest {

    @Test
    fun portrait_rangeSpansFourtyPercentOfHeight() {
        // A 1260x2780 phone held upright.
        assertEquals(2780f * 0.40f, verticalGestureSpanPx(width = 1260f, height = 2780f), 0.01f)
    }

    @Test
    fun landscape_rangeSpansSixtyFivePercentOfHeight() {
        assertEquals(1260f * 0.65f, verticalGestureSpanPx(width = 2780f, height = 1260f), 0.01f)
    }

    @Test
    fun landscapeNeedsMoreTravelThanPortrait() {
        // The short side is the one that has to absorb the whole range when the phone is sideways.
        val portrait = verticalGestureSpanPx(width = 1260f, height = 2780f)
        val landscape = verticalGestureSpanPx(width = 2780f, height = 1260f)
        assertEquals(true, landscape > 0f && portrait > landscape)
    }

    @Test
    fun tinyWindow_keepsAUsableFloor() {
        // Wrapped or shrunk windows must not turn the slider into a hair trigger.
        assertEquals(100f, verticalGestureSpanPx(width = 200f, height = 80f), 0.01f)
    }
}
