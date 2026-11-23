package dev.gyro.feature.player.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Horizontal seek span: one full screen width of travel covers this much timeline. The numbers are
 * a deliberate compromise between "a swipe must move something visible" on a feature and "a swipe
 * must not overshoot by minutes" on a short clip, so both ends are pinned here.
 */
class SeekSpanTest {

    private fun span(seconds: Long) = seekSpanMs(seconds * 1000L)

    @Test
    fun shortClip_spansTheWholeFile() {
        // Below the floor the span is capped by the duration: a 30 second clip is one screen wide.
        assertEquals(30_000f, span(30), 0.01f)
    }

    @Test
    fun mediumClip_usesTheFloor() {
        // 3 minutes * 10% is 18s, far too fine to traverse; the 90s floor takes over.
        assertEquals(90_000f, span(180), 0.01f)
        assertEquals(90_000f, span(600), 0.01f)
    }

    @Test
    fun episode_usesTenPercentOfDuration() {
        assertEquals(270_000f, span(2_700), 0.01f) // 45 minutes
    }

    @Test
    fun feature_isCappedAtTenMinutesPerScreen() {
        // 2 hours * 10% would be 720s; the ceiling keeps a long film traversable.
        assertEquals(600_000f, span(7_200), 0.01f)
        assertEquals(600_000f, span(14_400), 0.01f)
    }

    @Test
    fun spanNeverExceedsTheClip() {
        for (seconds in listOf(5L, 30L, 89L, 90L, 200L)) {
            assertTrue(seekSpanMs(seconds * 1000L) <= seconds * 1000f)
        }
    }

    @Test
    fun spanIsMonotonicInDuration() {
        var previous = 0f
        for (seconds in longArrayOf(0, 10, 60, 180, 900, 2_700, 7_200, 21_600)) {
            val current = seekSpanMs(seconds * 1000L)
            assertTrue(current >= previous)
            previous = current
        }
    }
}
