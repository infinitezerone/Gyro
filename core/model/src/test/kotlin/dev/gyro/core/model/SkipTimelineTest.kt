package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipTimelineTest {

    private val durationMs = 1_440_000L // 24:00

    private fun chaptersOf(vararg items: Pair<String, Long>): List<ChapterInfo> =
        items.mapIndexed { index, (title, timeMs) -> ChapterInfo(index = index, title = title, timeMs = timeMs) }

    private fun profile(
        intro: SkipRange? = null,
        outro: SkipRange? = null,
    ): SkipProfile = SkipProfile(
        scopeKey = "series:test",
        intro = intro,
        outro = outro,
    )

    @Test
    fun `a chapter defined intro leaves the cold open alone`() {
        val chapters = chaptersOf(
            "Main A" to 0L,
            "OP" to 72_000L,
            "Main B" to 162_000L,
            "ED" to 1_320_000L,
        )
        val plan = SkipTimeline.plan(
            durationMs = durationMs,
            chapters = chapters,
            globalIntroSeconds = 90,
            globalOutroSeconds = 0,
        )

        assertEquals(SkipRange(72_000L, 162_000L), plan.intro?.range)
        assertEquals(SkipOrigin.CHAPTER, plan.intro?.origin)
        // 冷开场不跳：这是单一来源语义相对「位置回退」的关键改进。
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
        // 1:23:00 之后是下集预告，不在片尾区间内，不该被吃进跳过。
        assertNull(SkipTimeline.activeAt(plan, 1_450_000L))
    }

    @Test
    fun `a calibrated profile overrides the chapter suggestion`() {
        val chapters = chaptersOf(
            "OP" to 12_000L,
            "Main" to 102_000L,
        )
        val plan = SkipTimeline.plan(
            durationMs = durationMs,
            profile = profile(intro = SkipRange(72_000L, 162_000L)),
            chapters = chapters,
        )

        assertEquals(SkipRange(72_000L, 162_000L), plan.intro?.range)
        assertEquals(SkipOrigin.CALIBRATED, plan.intro?.origin)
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
    fun `a chapter longer than half the file is ignored`() {
        val chapters = chaptersOf("OP" to 0L)
        val plan = SkipTimeline.plan(durationMs = 120_000L, chapters = chapters)

        assertNull(plan.intro)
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
    fun `calibration window uses full video when short and zooms head or tail when long`() {
        assertEquals(
            SkipCalibrationWindow(0L, 300_000L),
            SkipTimeline.calibrationWindow(SkipSegmentKind.INTRO, durationMs = 300_000L),
        )
        assertEquals(
            SkipCalibrationWindow(0L, 300_000L),
            SkipTimeline.calibrationWindow(SkipSegmentKind.OUTRO, durationMs = 300_000L),
        )

        // 24min video focuses on first 6min / last 6min by default
        assertEquals(
            SkipCalibrationWindow(0L, 360_000L),
            SkipTimeline.calibrationWindow(SkipSegmentKind.INTRO, durationMs = 1_440_000L),
        )
        assertEquals(
            SkipCalibrationWindow(1_080_000L, 1_440_000L),
            SkipTimeline.calibrationWindow(SkipSegmentKind.OUTRO, durationMs = 1_440_000L),
        )

        // Existing range beyond 6min expands window to enclose it
        assertEquals(
            SkipCalibrationWindow(0L, 450_000L),
            SkipTimeline.calibrationWindow(
                SkipSegmentKind.INTRO,
                durationMs = 1_440_000L,
                currentRange = SkipRange(330_000L, 420_000L),
            ),
        )
    }

    @Test
    fun `clampRangeForCalibration enforces max segment length and preserves main content`() {
        // Intro cannot exceed MAX_SEGMENT_MS or crowd main content / outro
        val clampedIntro = SkipTimeline.clampRangeForCalibration(
            kind = SkipSegmentKind.INTRO,
            candidateStartMs = 0L,
            candidateEndMs = 500_000L,
            adjustStart = false,
            durationMs = 600_000L,
            siblingRange = SkipRange(250_000L, 300_000L),
        )
        assertEquals(SkipRange(0L, 220_000L), clampedIntro)

        // Outro leaves >= MIN_MAIN_CONTENT_MS from intro end and from duration end
        val clampedOutro = SkipTimeline.clampRangeForCalibration(
            kind = SkipSegmentKind.OUTRO,
            candidateStartMs = 100_000L,
            candidateEndMs = 600_000L,
            adjustStart = true,
            durationMs = 600_000L,
            siblingRange = SkipRange(0L, 90_000L),
        )
        assertEquals(SkipRange(300_000L, 600_000L), clampedOutro) // limited to MAX_SEGMENT_MS = 300s
    }

    @Test
    fun `single bar handle clamps cap each end at MAX_SEGMENT_MS and keep main content`() {
        // 10 分钟视频：片头最长 5 分钟，且不能挤压片尾前 MIN_MAIN_CONTENT_MS
        assertEquals(
            SkipTimeline.MAX_SEGMENT_MS,
            SkipTimeline.clampIntroEndForSingleBar(
                candidateEndMs = 450_000L,
                currentOutroStartMs = 540_000L,
                durationMs = 600_000L,
            ),
        )
        assertEquals(
            270_000L,
            SkipTimeline.clampIntroEndForSingleBar(
                candidateEndMs = 350_000L,
                currentOutroStartMs = 300_000L,
                durationMs = 600_000L,
            ),
        )
        // 小于 1s 归零（取消片头）
        assertEquals(
            0L,
            SkipTimeline.clampIntroEndForSingleBar(
                candidateEndMs = 600L,
                currentOutroStartMs = 600_000L,
                durationMs = 600_000L,
            ),
        )

        // 片尾起点：最少留出 durationMs - MAX_SEGMENT_MS，且不侵占 intro + MIN_MAIN_CONTENT_MS
        assertEquals(
            300_000L,
            SkipTimeline.clampOutroStartForSingleBar(
                candidateStartMs = 150_000L,
                currentIntroEndMs = 90_000L,
                durationMs = 600_000L,
            ),
        )
        assertEquals(
            230_000L,
            SkipTimeline.clampOutroStartForSingleBar(
                candidateStartMs = 100_000L,
                currentIntroEndMs = 200_000L,
                durationMs = 450_000L,
            ),
        )
        // 距离片尾 < 1s 时吸附到总时长（取消片尾）
        assertEquals(
            600_000L,
            SkipTimeline.clampOutroStartForSingleBar(
                candidateStartMs = 599_400L,
                currentIntroEndMs = 60_000L,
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
