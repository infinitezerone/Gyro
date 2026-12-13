package dev.gyro.feature.player.component.common

import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class SkipRangeResolverTest {

    private val durationMs = 1_440_000L // 24 min

    @Test
    fun firstCalibrationAnchorsOppositeEdge() {
        assertEquals(
            0L to 90_000L,
            SkipRangeResolver.resolveCandidateBounds(
                SkipSegmentKind.INTRO, RangeEndpoint.END, 90_000L, existing = null, durationMs = durationMs,
            ),
        )
        assertEquals(
            15_000L to 105_000L,
            SkipRangeResolver.resolveCandidateBounds(
                SkipSegmentKind.INTRO, RangeEndpoint.START, 15_000L, existing = null, durationMs = durationMs,
            ),
        )
        assertEquals(
            1_320_000L to durationMs,
            SkipRangeResolver.resolveCandidateBounds(
                SkipSegmentKind.OUTRO, RangeEndpoint.START, 1_320_000L, existing = null, durationMs = durationMs,
            ),
        )
        assertEquals(
            1_310_000L to 1_400_000L,
            SkipRangeResolver.resolveCandidateBounds(
                SkipSegmentKind.OUTRO, RangeEndpoint.END, 1_400_000L, existing = null, durationMs = durationMs,
            ),
        )
    }

    @Test
    fun resettingStartWithinExistingEndUpdatesStartOnly() {
        val existing = SkipRange(10_000L, 100_000L)
        val (start, end) = SkipRangeResolver.resolveCandidateBounds(
            SkipSegmentKind.INTRO, RangeEndpoint.START, 25_000L, existing = existing, durationMs = durationMs,
        )
        assertEquals(25_000L, start)
        assertEquals(100_000L, end)
    }

    @Test
    fun resettingStartPastExistingEndShiftsEndForwardInsteadOfFailing() {
        val existing = SkipRange(0L, 60_000L)
        val (candStart, candEnd) = SkipRangeResolver.resolveCandidateBounds(
            SkipSegmentKind.INTRO, RangeEndpoint.START, 80_000L, existing = existing, durationMs = durationMs,
        )
        val clamped = SkipTimeline.clampRangeForBar(
            kind = SkipSegmentKind.INTRO,
            candidateStartMs = candStart,
            candidateEndMs = candEnd,
            adjustStart = true,
            durationMs = durationMs,
        )
        assertNotNull(clamped)
        assertEquals(80_000L, clamped!!.startMs)
        assertEquals(140_000L, clamped.endMs)

        // Outro anchors end to durationMs when start is moved past old end
        val existingOutro = SkipRange(1_320_000L, 1_380_000L)
        val (oStart, oEnd) = SkipRangeResolver.resolveCandidateBounds(
            SkipSegmentKind.OUTRO, RangeEndpoint.START, 1_400_000L, existing = existingOutro, durationMs = durationMs,
        )
        assertEquals(1_400_000L, oStart)
        assertEquals(durationMs, oEnd)
    }

    @Test
    fun resettingEndBeforeExistingStartShiftsStartBackwardInsteadOfFailing() {
        val existingIntro = SkipRange(40_000L, 120_000L)
        val (iStart, iEnd) = SkipRangeResolver.resolveCandidateBounds(
            SkipSegmentKind.INTRO, RangeEndpoint.END, 30_000L, existing = existingIntro, durationMs = durationMs,
        )
        assertEquals(0L, iStart)
        assertEquals(30_000L, iEnd)

        val existingOutro = SkipRange(1_350_000L, 1_440_000L)
        val (oStart, oEnd) = SkipRangeResolver.resolveCandidateBounds(
            SkipSegmentKind.OUTRO, RangeEndpoint.END, 1_300_000L, existing = existingOutro, durationMs = durationMs,
        )
        assertEquals(1_210_000L, oStart)
        assertEquals(1_300_000L, oEnd)
    }
}
