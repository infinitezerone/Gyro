package dev.gyro.feature.player

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the two states the scrub bar relies on: a finger release keeps the precise panel open, while
 * an explicit dismiss has to clear the in-flight scrub too. Leaving `active` set on dismiss pins the
 * controls visible, because the auto-hide timer refuses to run while a scrub is in flight — that is
 * exactly what a drag followed by a pull-down dismiss used to do.
 */
class PlayerScrubStateTest {

    @Test
    fun endKeepsThePrecisePanelOpenButStopsTheScrub() {
        val state = PlayerScrubState()
        state.begin(0.2f)
        state.enterPreciseSeeking(originMs = 0L, wasPlaying = false)

        state.end(0.35f)

        assertFalse(state.isActive)
        assertTrue(state.isPreciseSeeking)
    }

    @Test
    fun exitPreciseSeekingClearsAnInFlightScrub() {
        val state = PlayerScrubState()
        state.begin(0.4f)
        state.enterPreciseSeeking(originMs = 12_000L, wasPlaying = true)
        assertTrue(state.isActive)
        assertTrue(state.isPreciseSeeking)

        state.exitPreciseSeeking()

        assertFalse("a scrub left in flight pins the controls visible", state.isActive)
        assertFalse(state.isPreciseSeeking)
    }

    @Test
    fun galleryRangeModeOnlySwitchesWhilePreciseSeekingIsOpen() {
        val state = PlayerScrubState()

        state.selectRangeMode(GalleryRangeMode.AB_LOOP)
        assertEquals(null, state.rangeMode)

        state.enterPreciseSeeking(originMs = 0L, wasPlaying = false, mode = GalleryRangeMode.SKIP_INTRO)
        assertEquals(GalleryRangeMode.SKIP_INTRO, state.rangeMode)

        state.selectRangeMode(GalleryRangeMode.SKIP_OUTRO)
        assertEquals(GalleryRangeMode.SKIP_OUTRO, state.rangeMode)

        state.selectRangeMode(null)
        assertEquals(null, state.rangeMode)
    }

    @Test
    fun exitPreciseSeekingCollapsesTheExpandedRangeMode() {
        val state = PlayerScrubState()
        state.enterPreciseSeeking(originMs = 0L, wasPlaying = false, mode = GalleryRangeMode.SKIP_INTRO)

        state.exitPreciseSeeking()

        assertEquals(null, state.rangeMode)
    }

    @Test
    fun dispatchPreciseSeek_usesFallbackWhenNoCoordinatorIsAttached() {
        val state = PlayerScrubState()
        val issued = mutableListOf<Long>()

        state.dispatchPreciseSeek(12_345L, isScrubbing = false, fallbackSeek = issued::add)

        assertEquals(listOf(12_345L), issued)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun dispatchPreciseSeek_delegatesToCoordinatorAndResetClearsThrottle() =
        runTest(StandardTestDispatcher()) {
            var nowMs = 1_000L
            val uri: Uri = mockk { every { this@mockk.toString() } returns "file:///ep1.mp4" }
            val issued = mutableListOf<Long>()
            val state = PlayerScrubState(
                seekCoordinator = ScrubSeekCoordinator(
                    scope = backgroundScope,
                    activeUriProvider = { uri },
                    issueSeek = issued::add,
                    nowMs = { nowMs },
                ),
            )

            state.dispatchPreciseSeek(10_000L, isScrubbing = true)
            nowMs += 100L
            // Within 25ms same-frame jitter: suppressed.
            state.dispatchPreciseSeek(10_015L, isScrubbing = false)
            assertEquals(listOf(10_000L), issued)

            // After reset, the same position is dispatched again.
            state.resetSeekThrottle()
            state.dispatchPreciseSeek(10_015L, isScrubbing = false)
            assertEquals(listOf(10_000L, 10_015L), issued)
        }

    @Test
    fun endWithHoldPending_keepsDisplayFractionUntilClearedOrReset() {
        val state = PlayerScrubState()
        state.begin(0.25f)
        assertEquals(0.25f, state.displayFraction)

        state.end(0.6f, holdPending = true)
        assertFalse(state.isActive)
        assertEquals(0.6f, state.pendingSeekFraction)
        assertEquals(0.6f, state.displayFraction)

        state.clearPendingSeek()
        assertEquals(null, state.pendingSeekFraction)
        assertEquals(null, state.displayFraction)

        // begin, exitPreciseSeeking, and cancel all clear any lingering pendingSeekFraction
        state.end(0.7f, holdPending = true)
        state.begin(0.1f)
        assertEquals(null, state.pendingSeekFraction)

        state.end(0.8f, holdPending = true)
        state.exitPreciseSeeking()
        assertEquals(null, state.pendingSeekFraction)

        state.end(0.9f, holdPending = true)
        state.cancel()
        assertEquals(null, state.pendingSeekFraction)
    }
}
