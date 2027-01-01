package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipTimelineTest {

    private val durationMs = 1_440_000L // 24:00

    private fun profile(
        intro: SkipRange? = null,
        outro: SkipRange? = null,
    ): SkipProfile = SkipProfile(
        scopeKey = "series:test",
        intro = intro,
        outro = outro,
    )

    @Test
    fun `a calibrated profile overrides global seconds and supports cold opens`() {
        val plan = SkipTimeline.plan(
            durationMs = durationMs,
            profile = profile(intro = SkipRange(72_000L, 162_000L)),
            globalIntroSeconds = 90,
        )

        assertEquals(SkipRange(72_000L, 162_000L), plan.intro?.range)
        assertEquals(SkipOrigin.CALIBRATED, plan.intro?.origin)
        assertNull(SkipTimeline.activeAt(plan, 30_000L))
        assertEquals(
            SkipSegmentKind.INTRO,
            SkipTimeline.activeAt(plan, 100_000L)?.kind,
        )
    }

    @Test
    fun `an outro may end before the file does`() {
        val plan = SkipTimeline.plan(
            durationMs = 1_500_000L,
            profile = profile(outro = SkipRange(1_320_000L, 1_380_000L)),
        )

        assertEquals(SkipOrigin.CALIBRATED, plan.outro?.origin)
        assertEquals(1_380_000L, SkipTimeline.activeAt(plan, 1_330_000L)?.range?.endMs)
        assertNull(SkipTimeline.activeAt(plan, 1_450_000L))
    }

    @Test
    fun `an outro that crowds the intro is dropped`() {
        val plan = SkipTimeline.plan(
            durationMs = 600_000L,
            profile = profile(
                intro = SkipRange(0L, 100_000L),
                outro = SkipRange(50_000L, 200_000L),
            ),
        )

        assertNotNull(plan.intro)
        assertNull(plan.outro)
    }

    @Test
    fun `an outro too close to the intro is dropped`() {
        val plan = SkipTimeline.plan(
            durationMs = 600_000L,
            profile = profile(
                intro = SkipRange(0L, 60_000L),
                outro = SkipRange(70_000L, 120_000L),
            ),
        )

        assertNotNull(plan.intro)
        assertNull(plan.outro)
    }

    @Test
    fun `ranges above the segment cap fall through to lower priority sources`() {
        val plan = SkipTimeline.plan(
            durationMs = 1_200_000L,
            profile = profile(intro = SkipRange(0L, SkipTimeline.MAX_SEGMENT_MS + 1_000L)),
            globalIntroSeconds = 60,
        )

        assertEquals(SkipOrigin.GLOBAL, plan.intro?.origin)
        assertEquals(SkipRange(0L, 60_000L), plan.intro?.range)
    }

    @Test
    fun `an unknown duration yields an empty plan`() {
        val plan = SkipTimeline.plan(
            durationMs = 0L,
            profile = profile(intro = SkipRange(0L, 90_000L)),
            globalIntroSeconds = 90,
            globalOutroSeconds = 90,
        )

        assertTrue(!plan.hasAny)
        assertNull(SkipTimeline.activeAt(plan, 10_000L))
    }

    @Test
    fun `global defaults still apply when there is nothing else`() {
        val plan = SkipTimeline.plan(
            durationMs = 600_000L,
            globalIntroSeconds = 90,
            globalOutroSeconds = 60,
        )

        assertEquals(SkipRange(0L, 90_000L), plan.intro?.range)
        assertEquals(SkipRange(540_000L, 600_000L), plan.outro?.range)
        assertEquals(SkipOrigin.GLOBAL, SkipTimeline.activeAt(plan, 10_000L)?.origin)
    }

    @Test
    fun `an intro that would swallow the main content is rejected`() {
        val plan = SkipTimeline.plan(durationMs = 100_000L, globalIntroSeconds = 90)

        assertNull(plan.intro)
    }

    @Test
    fun `the end guard stops re-triggering right before the range ends`() {
        val plan = SkipTimeline.plan(durationMs = 600_000L, globalIntroSeconds = 90)

        assertNotNull(SkipTimeline.activeAt(plan, 88_000L))
        assertNull(SkipTimeline.activeAt(plan, 89_500L))
        assertNull(SkipTimeline.activeAt(plan, 90_000L))
    }

    @Test
    fun `short or unknown duration videos do not support calibration`() {
        assertFalse(SkipTimeline.supportsCalibration(0L))
        assertFalse(SkipTimeline.supportsCalibration(-1L))
        assertFalse(SkipTimeline.supportsCalibration(45_000L))
        assertFalse(SkipTimeline.supportsCalibration(59_999L))
        assertTrue(SkipTimeline.supportsCalibration(60_000L))
        assertTrue(SkipTimeline.supportsCalibration(1_440_000L))
    }

    @Test
    fun `segmentWindow uses full video up to 8m and 6m head or tail when longer`() {
        assertEquals(
            SkipBarWindow(0L, 300_000L),
            SkipTimeline.segmentWindow(SkipSegmentKind.INTRO, durationMs = 300_000L),
        )
        assertEquals(
            SkipBarWindow(0L, 360_000L),
            SkipTimeline.segmentWindow(SkipSegmentKind.INTRO, durationMs = 1_440_000L),
        )
        assertEquals(
            SkipBarWindow(1_080_000L, 1_440_000L),
            SkipTimeline.segmentWindow(SkipSegmentKind.OUTRO, durationMs = 1_440_000L),
        )
        assertEquals(
            SkipBarWindow(0L, 450_000L),
            SkipTimeline.segmentWindow(
                SkipSegmentKind.INTRO,
                durationMs = 1_440_000L,
                currentRange = SkipRange(330_000L, 420_000L),
            ),
        )
    }

    @Test
    fun `clampRangeForBar enforces length cap, main content gap, and collapse-to-off`() {
        // Freely adjusting the cold-open start is allowed, but not above MAX_SEGMENT_MS and keeping at least MIN_MAIN_CONTENT_MS from the outro
        assertEquals(
            SkipRange(60_000L, 220_000L),
            SkipTimeline.clampRangeForBar(
                kind = SkipSegmentKind.INTRO,
                candidateStartMs = 60_000L,
                candidateEndMs = 280_000L,
                adjustStart = false,
                durationMs = 600_000L,
                siblingRange = SkipRange(250_000L, 300_000L),
            ),
        )
        // The outro supports an end earlier than the full duration (leaving room for next-episode previews or bonus scenes)
        assertEquals(
            SkipRange(1_260_000L, 1_350_000L),
            SkipTimeline.clampRangeForBar(
                kind = SkipSegmentKind.OUTRO,
                candidateStartMs = 1_260_000L,
                candidateEndMs = 1_350_000L,
                adjustStart = true,
                durationMs = 1_440_000L,
                siblingRange = SkipRange(0L, 90_000L),
            ),
        )
        // When both handles close below MIN_BAR_RANGE_MS the segment is disabled automatically (null)
        assertNull(
            SkipTimeline.clampRangeForBar(
                kind = SkipSegmentKind.INTRO,
                candidateStartMs = 60_000L,
                candidateEndMs = 62_000L,
                adjustStart = false,
                durationMs = 600_000L,
            ),
        )
        assertNull(
            SkipTimeline.clampRangeForBar(
                kind = SkipSegmentKind.OUTRO,
                candidateStartMs = 598_000L,
                candidateEndMs = 600_000L,
                adjustStart = true,
                durationMs = 600_000L,
            ),
        )
    }

    @Test
    fun `upcomingBefore fires only within lead window before segment start`() {
        val plan = SkipTimeline.plan(
            durationMs = 600_000L,
            profile = profile(
                intro = SkipRange(30_000L, 120_000L),
                outro = SkipRange(510_000L, 600_000L),
            ),
        )

        assertNull(SkipTimeline.upcomingBefore(plan, positionMs = 26_000L))
        val introUpcoming = SkipTimeline.upcomingBefore(plan, positionMs = 27_500L)
        assertNotNull(introUpcoming)
        assertEquals(SkipSegmentKind.INTRO, introUpcoming!!.kind)
        assertEquals(2_500L, introUpcoming.remainingMs)
        assertNull(SkipTimeline.upcomingBefore(plan, positionMs = 30_000L))

        val outroUpcoming = SkipTimeline.upcomingBefore(plan, positionMs = 508_200L)
        assertNotNull(outroUpcoming)
        assertEquals(SkipSegmentKind.OUTRO, outroUpcoming!!.kind)
        assertEquals(1_800L, outroUpcoming.remainingMs)

        // Intro starting at 0:00 has no pre-skip countdown
        val zeroIntroPlan = SkipTimeline.plan(
            durationMs = 600_000L,
            profile = profile(intro = SkipRange(0L, 90_000L)),
        )
        assertNull(SkipTimeline.upcomingBefore(zeroIntroPlan, positionMs = 0L))
    }
}
