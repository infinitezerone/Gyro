package dev.gyro.core.model

import org.junit.Assert.assertEquals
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
        level: SkipScopeLevel = SkipScopeLevel.SERIES,
    ): SkipProfile = SkipProfile(
        scopeKey = "series:test",
        level = level,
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

        assertEquals(SkipOrigin.SERIES, plan.outro?.origin)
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
            profile = profile(intro = SkipRange(72_000L, 162_000L), level = SkipScopeLevel.FILE),
            chapters = chapters,
        )

        assertEquals(SkipRange(72_000L, 162_000L), plan.intro?.range)
        assertEquals(SkipOrigin.FILE, plan.intro?.origin)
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
}
