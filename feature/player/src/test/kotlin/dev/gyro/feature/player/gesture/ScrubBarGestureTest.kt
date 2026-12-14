package dev.gyro.feature.player.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubBarGestureTest {

    private val slop = 16f

    @Test
    fun yieldToParent_yieldsOnVerticalDragAndNeverTriggersHorizontal() {
        assertEquals(
            ScrubMoveDecision.YIELD_VERTICAL,
            resolveScrubMove(
                dx = 6f,
                dy = 20f,
                touchSlopPx = slop,
                horizontalCommitFactor = 1f,
                verticalPolicy = ScrubVerticalPolicy.YIELD_TO_PARENT,
            ),
        )
        assertEquals(
            ScrubMoveDecision.LOCK_HORIZONTAL,
            resolveScrubMove(
                dx = 24f,
                dy = 10f,
                touchSlopPx = slop,
                horizontalCommitFactor = 1f,
                verticalPolicy = ScrubVerticalPolicy.YIELD_TO_PARENT,
            ),
        )
        assertEquals(
            ScrubMoveDecision.UNDECIDED,
            resolveScrubMove(
                dx = 12f,
                dy = 12f,
                touchSlopPx = slop,
                horizontalCommitFactor = 1f,
                verticalPolicy = ScrubVerticalPolicy.YIELD_TO_PARENT,
            ),
        )
    }

    @Test
    fun pullUpPolicy_triggersPullUpOnlyAfterPullUpGateWithVerticalDominance() {
        val pullUpThreshold = 48f
        assertEquals(
            ScrubMoveDecision.UNDECIDED,
            resolveScrubMove(
                dx = 0f,
                dy = -30f,
                touchSlopPx = slop,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicy = ScrubVerticalPolicy.PULL_UP_TO_PRECISE_SEEK,
                pullUpThresholdPx = pullUpThreshold,
            ),
        )
        assertEquals(
            ScrubMoveDecision.TRIGGER_PULL_UP,
            resolveScrubMove(
                dx = 10f,
                dy = -50f,
                touchSlopPx = slop,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicy = ScrubVerticalPolicy.PULL_UP_TO_PRECISE_SEEK,
                pullUpThresholdPx = pullUpThreshold,
            ),
        )
        // Too diagonal for VERTICAL_DRAG_DOMINANCE (1.5x): stays undecided rather than false-opening.
        assertEquals(
            ScrubMoveDecision.UNDECIDED,
            resolveScrubMove(
                dx = 40f,
                dy = -50f,
                touchSlopPx = slop,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicy = ScrubVerticalPolicy.PULL_UP_TO_PRECISE_SEEK,
                pullUpThresholdPx = pullUpThreshold,
            ),
        )
    }

    @Test
    fun nonePolicy_ignoresVerticalMovementAndOnlyCommitsHorizontal() {
        assertEquals(
            ScrubMoveDecision.UNDECIDED,
            resolveScrubMove(
                dx = 4f,
                dy = -80f,
                touchSlopPx = slop,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicy = ScrubVerticalPolicy.NONE,
                pullUpThresholdPx = 48f,
            ),
        )
        assertEquals(
            ScrubMoveDecision.LOCK_HORIZONTAL,
            resolveScrubMove(
                dx = slop * HORIZONTAL_SEEK_COMMIT_FACTOR,
                dy = 0f,
                touchSlopPx = slop,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicy = ScrubVerticalPolicy.NONE,
            ),
        )
    }

    @Test
    fun pullDownDismiss_takesPrecedenceWhenThresholdPositive() {
        assertEquals(
            ScrubMoveDecision.DISMISS_PULL_DOWN,
            resolveScrubMove(
                dx = 15f,
                dy = 60f,
                touchSlopPx = slop,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicy = ScrubVerticalPolicy.NONE,
                pullDownDismissThresholdPx = 60f,
            ),
        )
    }

    @Test
    fun isScrubTapRelease_rejectsConsumedAndOutOfSlopReleases() {
        assertTrue(isScrubTapRelease(dx = 4f, dy = -6f, touchSlopPx = slop, isConsumed = false))
        assertFalse(isScrubTapRelease(dx = 0f, dy = 0f, touchSlopPx = slop, isConsumed = true))
        assertFalse(isScrubTapRelease(dx = slop, dy = 0f, touchSlopPx = slop, isConsumed = false))
        assertFalse(isScrubTapRelease(dx = 0f, dy = slop, touchSlopPx = slop, isConsumed = false))
    }
}
