package dev.gyro.core.designsystem.theme

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroBounceOverscrollTest {

    private val maxOffsetPx = 300f

    @Test
    fun rubberBand_isMonotonicAndBounded() {
        var previous = 0f
        var raw = 0f
        while (raw <= 10_000f) {
            val mapped = rubberBand(raw, maxOffsetPx)
            assertTrue("Expected monotonic increase at $raw ($mapped < $previous)", mapped >= previous)
            assertTrue("Expected bounded below maxOffsetPx at $raw ($mapped)", mapped < maxOffsetPx)
            previous = mapped
            raw += 100f
        }
        assertEquals(0f, rubberBand(0f, maxOffsetPx), 0f)
        assertEquals(-rubberBand(400f, maxOffsetPx), rubberBand(-400f, maxOffsetPx), 0.001f)
    }

    @Test
    fun inverseRubberBand_roundTripsRubberBand() {
        for (raw in listOf(-2_000f, -500f, -50f, 0f, 50f, 500f, 2_000f)) {
            val visual = rubberBand(raw, maxOffsetPx)
            val restored = inverseRubberBand(visual, maxOffsetPx)
            assertEquals("Round-trip failed for raw=$raw", raw, restored, 0.5f)
        }
    }

    @Test
    fun applyToScroll_accumulatesUserInputUnwindsAndIgnoresSideEffect() {
        val effect = GyroBounceOverscrollEffect(maxOffsetPx)

        // SideEffect ticks must never accumulate overscroll
        val sideEffectConsumed = effect.applyToScroll(
            delta = Offset(0f, 120f),
            source = NestedScrollSource.SideEffect,
            performScroll = { Offset.Zero },
        )
        assertEquals(Offset.Zero, sideEffectConsumed)
        assertEquals(0f, effect.rawPullY, 0f)
        assertEquals(0f, effect.visualOffsetY, 0f)

        // UserInput past edge accumulates rawPullY monotonically
        effect.applyToScroll(
            delta = Offset(0f, 200f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )
        val firstVisual = effect.visualOffsetY
        assertEquals(200f, effect.rawPullY, 0.01f)
        assertTrue(firstVisual > 0f)
        assertTrue(effect.isInProgress)

        effect.applyToScroll(
            delta = Offset(0f, 200f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )
        assertEquals(400f, effect.rawPullY, 0.01f)
        assertTrue(effect.visualOffsetY > firstVisual)

        // Opposite drag unwinds overscroll first before forwarding remainder
        var forwarded = Offset.Zero
        effect.applyToScroll(
            delta = Offset(0f, -500f),
            source = NestedScrollSource.UserInput,
            performScroll = { rem ->
                forwarded = rem
                rem
            },
        )
        assertEquals(0f, effect.rawPullY, 0.01f)
        assertEquals(0f, effect.visualOffsetY, 0.01f)
        assertEquals(-100f, forwarded.y, 0.01f)
        assertFalse(effect.isInProgress)
    }

    @Test
    fun applyToFling_springsBackToZero() = runTest {
        val effect = GyroBounceOverscrollEffect(maxOffsetPx)
        effect.applyToScroll(
            delta = Offset(0f, 300f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )
        assertTrue(effect.visualOffsetY > 0f)

        withContext(StepFrameClock()) {
            effect.applyToFling(
                velocity = Velocity(0f, -1_200f),
                performFling = { Velocity.Zero },
            )
        }

        assertEquals(0f, effect.rawPullY, 0f)
        assertEquals(0f, effect.visualOffsetY, 0f)
        assertFalse(effect.isInProgress)
    }

    @Test
    fun applyToFling_impulseBounceSettlesToZero() = runTest {
        val effect = GyroBounceOverscrollEffect(maxOffsetPx)
        var maxSeenVisual = 0f

        withContext(StepFrameClock { maxSeenVisual = maxOf(maxSeenVisual, kotlin.math.abs(effect.visualOffsetY)) }) {
            effect.applyToFling(
                velocity = Velocity(0f, 2_500f),
                performFling = { Velocity.Zero },
            )
        }

        assertTrue("Expected impulse bounce displacement > 0", maxSeenVisual > 0f)
        assertEquals(0f, effect.rawPullY, 0f)
        assertEquals(0f, effect.visualOffsetY, 0f)
    }

    @Test
    fun applyToScroll_subpixelRoundingInMiddleOfListDoesNotKillFling() = runTest {
        val effect = GyroBounceOverscrollEffect(maxOffsetPx)

        repeat(20) {
            effect.applyToScroll(
                delta = Offset(0f, -12.4f),
                source = NestedScrollSource.UserInput,
                performScroll = { Offset(0f, -12f) },
            )
        }

        assertEquals(0f, effect.rawPullY, 0f)
        assertEquals(0f, effect.visualOffsetY, 0f)
        assertFalse(effect.isInProgress)

        var flungVelocity = Velocity.Zero
        withContext(StepFrameClock()) {
            effect.applyToFling(
                velocity = Velocity(0f, -3_000f),
                performFling = { vel ->
                    flungVelocity = vel
                    vel
                },
            )
        }

        assertEquals(-3_000f, flungVelocity.y, 0f)
    }

    @Test
    fun applyToScroll_cancelsInFlightBounceAnimationOnUserInput() = runTest {
        val effect = GyroBounceOverscrollEffect(maxOffsetPx)
        effect.applyToScroll(
            delta = Offset(0f, 300f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )

        val clock = ManualFrameClock()
        val flingJob = launch(clock) {
            effect.applyToFling(
                velocity = Velocity(0f, 0f),
                performFling = { Velocity.Zero },
            )
        }

        // Advance two frames so the spring-back animation is actively mid-flight
        runCurrent()
        clock.advanceFrame()
        runCurrent()
        clock.advanceFrame()
        runCurrent()

        val midFlightVisual = effect.visualOffsetY
        assertTrue("Expected spring-back to be mid-flight ($midFlightVisual)", midFlightVisual > 0f)

        // New user input catches the list mid-rebound and cancels the bounce job cleanly
        effect.applyToScroll(
            delta = Offset(0f, 50f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )
        runCurrent()

        val expectedVisualAfterCatch = effect.visualOffsetY
        assertTrue(expectedVisualAfterCatch > midFlightVisual)
        assertTrue("Expected flingJob to complete after bounce cancellation", flingJob.isCompleted)
        assertEquals(expectedVisualAfterCatch, effect.visualOffsetY, 0f)
    }

    @Test
    fun springBack_preservesInwardReleaseVelocityOnly() {
        val effect = GyroBounceOverscrollEffect(maxOffsetPx)

        assertTrue(effect.inwardReleaseVelocity(currentVisual = 60f, releaseVelocity = -1_000f) < 0f)
        assertEquals(0f, effect.inwardReleaseVelocity(currentVisual = 60f, releaseVelocity = 1_000f), 0f)
        assertTrue(effect.inwardReleaseVelocity(currentVisual = -60f, releaseVelocity = 1_000f) > 0f)
        assertEquals(0f, effect.inwardReleaseVelocity(currentVisual = -60f, releaseVelocity = -1_000f), 0f)
        assertEquals(0f, effect.inwardReleaseVelocity(currentVisual = 0f, releaseVelocity = -1_000f), 0f)
    }

    @Test
    fun factory_usesValueEquality() {
        val a = GyroBounceOverscrollFactory(300f)
        val b = GyroBounceOverscrollFactory(300f)
        val c = GyroBounceOverscrollFactory(360f)

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a == c)
    }

    private class ManualFrameClock(
        private val stepNanos: Long = 16_000_000L,
    ) : MonotonicFrameClock {
        private var currentNanos = 0L
        private var nextFrame = CompletableDeferred<Long>()

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            val frameTime = nextFrame.await()
            return onFrame(frameTime)
        }

        fun advanceFrame() {
            currentNanos += stepNanos
            val deferred = nextFrame
            nextFrame = CompletableDeferred()
            deferred.complete(currentNanos)
        }
    }

    private class StepFrameClock(
        private val stepNanos: Long = 16_000_000L,
        private val onFrame: () -> Unit = {},
    ) : MonotonicFrameClock {
        private var currentNanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            currentNanos += stepNanos
            val result = onFrame(currentNanos)
            this.onFrame()
            return result
        }
    }
}
