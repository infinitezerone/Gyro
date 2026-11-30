package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipIntroOutroTest {

    @Test
    fun chapterTitleMatching_recognizesOpEdAndAvoidsFalsePositives() {
        assertTrue(SkipIntroOutroResolver.isIntroChapterTitle("OP"))
        assertTrue(SkipIntroOutroResolver.isIntroChapterTitle("Opening Theme"))
        assertTrue(SkipIntroOutroResolver.isIntroChapterTitle("Intro"))
        assertTrue(SkipIntroOutroResolver.isIntroChapterTitle("片头曲"))
        assertTrue(SkipIntroOutroResolver.isIntroChapterTitle("オープニング"))

        assertFalse(SkipIntroOutroResolver.isIntroChapterTitle("Stop"))
        assertFalse(SkipIntroOutroResolver.isIntroChapterTitle("Option 1"))
        assertFalse(SkipIntroOutroResolver.isIntroChapterTitle("Top Story"))

        assertTrue(SkipIntroOutroResolver.isOutroChapterTitle("ED"))
        assertTrue(SkipIntroOutroResolver.isOutroChapterTitle("Ending"))
        assertTrue(SkipIntroOutroResolver.isOutroChapterTitle("End Credits"))
        assertTrue(SkipIntroOutroResolver.isOutroChapterTitle("片尾"))
        assertTrue(SkipIntroOutroResolver.isOutroChapterTitle("エンディング"))

        assertFalse(SkipIntroOutroResolver.isOutroChapterTitle("Edited Cut"))
        assertFalse(SkipIntroOutroResolver.isOutroChapterTitle("Red Dawn"))
        assertFalse(SkipIntroOutroResolver.isOutroChapterTitle("Episode 01"))
    }

    @Test
    fun resolveActiveSkipSegment_prefersChaptersOverManualAndRespectsGuards() {
        val chapters = listOf(
            ChapterInfo(index = 0, title = "OP", timeMs = 12_000L),
            ChapterInfo(index = 1, title = "Main Part", timeMs = 102_000L),
            ChapterInfo(index = 2, title = "ED", timeMs = 1_200_000L),
            ChapterInfo(index = 3, title = "Preview", timeMs = 1_290_000L),
        )
        val durationMs = 1_320_000L

        // 有章节时片头只认章节：冷开场（OP 之前的正片）不再被全局秒数误吞。
        assertNull(
            SkipIntroOutroResolver.resolveActiveSkipSegment(
                timePosMs = 5_000L,
                durationMs = durationMs,
                chapters = chapters,
                skipIntroSeconds = 90,
                skipOutroSeconds = 90,
            )
        )

        // Inside OP chapter: chapter beats manual intro duration
        val introChapter = SkipIntroOutroResolver.resolveActiveSkipSegment(
            timePosMs = 30_000L,
            durationMs = durationMs,
            chapters = chapters,
            skipIntroSeconds = 90,
            skipOutroSeconds = 90,
        )
        assertNotNull(introChapter)
        assertTrue(introChapter!!.fromChapter)
        assertEquals(SkipSegmentKind.INTRO, introChapter.kind)
        assertEquals(12_000L, introChapter.startMs)
        assertEquals(102_000L, introChapter.endMs)

        // Inside ED chapter with post-credits preview after it
        val outroChapter = SkipIntroOutroResolver.resolveActiveSkipSegment(
            timePosMs = 1_230_000L,
            durationMs = durationMs,
            chapters = chapters,
            skipIntroSeconds = 0,
            skipOutroSeconds = 0,
        )
        assertNotNull(outroChapter)
        assertTrue(outroChapter!!.fromChapter)
        assertEquals(SkipSegmentKind.OUTRO, outroChapter.kind)
        assertEquals(1_290_000L, outroChapter.endMs)

        // Short clip guard: manual 90s intro should not trigger on 100s clip
        assertNull(
            SkipIntroOutroResolver.resolveActiveSkipSegment(
                timePosMs = 10_000L,
                durationMs = 100_000L,
                chapters = emptyList(),
                skipIntroSeconds = 90,
                skipOutroSeconds = 0,
            )
        )

        // Overlong chapter guard (> 50% of video duration) is ignored
        val giantChapter = listOf(ChapterInfo(index = 0, title = "OP", timeMs = 0L))
        assertNull(
            SkipIntroOutroResolver.resolveActiveSkipSegment(
                timePosMs = 10_000L,
                durationMs = 120_000L,
                chapters = giantChapter,
                skipIntroSeconds = 0,
                skipOutroSeconds = 0,
            )
        )
    }
}
