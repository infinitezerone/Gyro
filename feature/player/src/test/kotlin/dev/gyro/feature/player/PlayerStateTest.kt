package dev.gyro.feature.player

import kotlinx.coroutines.Dispatchers
import dev.gyro.feature.player.gesture.GestureHudStateHolder
import kotlinx.coroutines.CoroutineScope
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.gesture.PlayerZoomState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the timed behaviour that used to live inline in `PlayerScreen`: when the controls may
 * auto-hide.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerStateTest {

    private fun state() = PlayerState(
        scrubState = PlayerScrubState(),
        zoomState = PlayerZoomState(),
        gestureHud = GestureHudStateHolder(CoroutineScope(Dispatchers.Unconfined)),
        activity = null,
    )

    @Test
    fun autoHideRunsWithVisibleControlsEvenWhenPaused() {
        val subject = state()

        assertTrue(subject.canAutoHide(isScrubbing = false, isPipLayout = false))

        subject.hideControls()
        assertFalse(
            "hidden controls have nothing left to hide",
            subject.canAutoHide(isScrubbing = false, isPipLayout = false),
        )
        subject.showControls()

        assertFalse("scrubbing", subject.canAutoHide(isScrubbing = true, isPipLayout = false))
        assertFalse("precise seeking", subject.canAutoHide(isScrubbing = false, isPipLayout = false, isPreciseSeeking = true))
        assertFalse("PiP", subject.canAutoHide(isScrubbing = false, isPipLayout = true))

        subject.isLocked = true
        assertTrue("locked unlock button should also auto-hide", subject.canAutoHide(isScrubbing = false, isPipLayout = false))
        subject.isLocked = false

        subject.activeSheetTab = PlayerSheetRoute.STATS_INFO
        assertFalse("sheet open", subject.canAutoHide(isScrubbing = false, isPipLayout = false))
        subject.activeSheetTab = null
        assertTrue("back to normal", subject.canAutoHide(isScrubbing = false, isPipLayout = false))
    }

    @Test
    fun showNotice_updatesMessageAndMonotonicTrigger_clearNoticeResetsMessage() {
        val subject = PlayerState(
            scrubState = PlayerScrubState(),
            zoomState = PlayerZoomState(),
            gestureHud = GestureHudStateHolder(CoroutineScope(Dispatchers.Unconfined)),
            activity = null,
        )
        subject.showNotice("  ")
        assertEquals(0, subject.noticeTrigger)

        subject.showNotice("Saved")
        assertEquals("Saved", subject.noticeMessage)
        assertEquals(1, subject.noticeTrigger)

        subject.showNotice("Saved")
        assertEquals(2, subject.noticeTrigger)

        subject.clearNotice()
        assertNull(subject.noticeMessage)
    }

    @Test
    fun autoHideClosesTheControlsAfterTheIdleWindow() = runTest {
        val subject = state()

        val job = launch { subject.autoHideAfter() }
        runCurrent()
        assertTrue("still visible before the window elapses", subject.showControls)

        advanceTimeBy(3_600L)
        runCurrent()
        job.join()

        assertFalse(subject.showControls)
    }

    @Test
    fun scrubStateTracksPreciseSeekingLifecycle() {
        val scrub = PlayerScrubState()
        assertFalse(scrub.isActive)
        assertFalse(scrub.isPreciseSeeking)

        scrub.begin(0.35f)
        assertTrue(scrub.isActive)
        org.junit.Assert.assertEquals(0.35f, scrub.fraction, 0.0001f)
        assertFalse(scrub.isPreciseSeeking)

        scrub.enterPreciseSeeking(originMs = 35_000L, wasPlaying = true)
        assertTrue(scrub.isPreciseSeeking)
        org.junit.Assert.assertEquals(35_000L, scrub.originTimeMs)
        assertTrue(scrub.wasPlayingBeforePreciseSeek)

        scrub.update(0.42f)
        org.junit.Assert.assertEquals(0.42f, scrub.fraction, 0.0001f)
        assertTrue(scrub.isPreciseSeeking)

        // On finger release, active becomes false but isPreciseSeeking remains TRUE (holding open!)
        scrub.end(0.42f)
        assertFalse(scrub.isActive)
        assertTrue("Precise seeking panel must remain held open on finger lift", scrub.isPreciseSeeking)

        scrub.exitPreciseSeeking()
        assertFalse(scrub.isPreciseSeeking)
    }

    @Test
    fun externalSheetOpenBlocksAutoHideIndependentlyOfActiveSheetTab() {
        val subject = state()
        assertFalse(subject.isAnySheetOpen)
        assertTrue(subject.canAutoHide(isScrubbing = false, isPipLayout = false))

        subject.setExternalSheetOpen("cast_or_hls", true)
        assertTrue(subject.isAnySheetOpen)
        assertFalse("external sheet open must pause auto-hide", subject.canAutoHide(isScrubbing = false, isPipLayout = false))

        subject.setExternalSheetOpen("modal_pickers", true)
        subject.setExternalSheetOpen("cast_or_hls", false)
        assertTrue("second external sheet still open", subject.isAnySheetOpen)
        assertFalse(subject.canAutoHide(isScrubbing = false, isPipLayout = false))

        subject.setExternalSheetOpen("modal_pickers", false)
        assertFalse(subject.isAnySheetOpen)
        assertTrue(subject.canAutoHide(isScrubbing = false, isPipLayout = false))
    }

    @Test
    fun sheetMotionTokensDoNotClobberEachOther() {
        val subject = state()
        assertFalse(subject.isSheetMotionActive)

        subject.setSheetMotionActive("settings", true)
        subject.setSheetMotionActive("cast", true)
        assertTrue(subject.isSheetMotionActive)

        // Disposing one sheet while another is animating must keep motion active.
        subject.setSheetMotionActive("settings", false)
        assertTrue(subject.isSheetMotionActive)

        subject.setSheetMotionActive("cast", false)
        assertFalse(subject.isSheetMotionActive)
    }
}
