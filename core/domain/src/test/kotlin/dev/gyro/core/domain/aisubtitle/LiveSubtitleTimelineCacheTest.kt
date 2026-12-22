package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveSubtitleTimelineCacheTest {

    @Test
    fun distinctShortCuesAreNotDiscardedAsDuplicates() {
        val cache = LiveSubtitleTimelineCache()
        cache.upsertCues(
            listOf(
                LiveSubtitleCue(1_000L, 1_150L, "Yes"),
                LiveSubtitleCue(1_120L, 1_300L, "No"),
            ),
        )
        assertEquals(listOf("Yes", "No"), cache.snapshotCommittedCues().map { it.originalText })
        assertEquals("Yes", cache.activeCueAt(1_050L)?.originalText)
        assertEquals("No", cache.activeCueAt(1_200L)?.originalText)
    }

    @Test
    fun sameStartDistinctCuesRemainVisibleAndRepeatedUpdatesDoNotDuplicate() {
        val cache = LiveSubtitleTimelineCache()
        val first = LiveSubtitleCue(1_000L, 2_000L, "First")
        val second = LiveSubtitleCue(1_000L, 1_800L, "Second")
        cache.upsertCues(listOf(first, second))
        assertEquals("First", cache.activeCueAt(1_100L)?.originalText)
        assertEquals("Second", cache.activeCueAt(1_600L)?.originalText)
        cache.upsertCues(listOf(second))
        assertEquals(listOf("First", "Second"), cache.snapshotCommittedCues().map { it.originalText })
    }

    @Test
    fun coveredIntervals_mergeAndReportGapsCorrectly() {
        val cache = LiveSubtitleTimelineCache()
        cache.markCovered(0L, 4_000L)
        cache.markCovered(8_000L, 12_000L)
        cache.markCovered(4_000L, 8_000L)

        assertNull(cache.nextUncoveredPositionMs(fromMs = 0L, horizonMs = 12_000L))
        assertEquals(12_000L, cache.nextUncoveredPositionMs(fromMs = 2_000L, horizonMs = 15_000L))
        assertEquals(12_000L, cache.bufferedUntil(fromMs = 0L))
    }

    @Test
    fun cues_reconcileOverlapsTrackActiveAndSupplyContextWindow() {
        val cache = LiveSubtitleTimelineCache()
        cache.upsertCues(
            listOf(
                LiveSubtitleCue(1_000L, 2_000L, "Line 1", isProvisional = false),
                LiveSubtitleCue(2_100L, 3_000L, "Draft 2", isProvisional = true),
                LiveSubtitleCue(3_200L, 4_500L, "Line 3", isProvisional = false),
            ),
        )
        // Finalized cue overlapping provisional Draft 2 replaces it cleanly.
        cache.upsertCues(listOf(LiveSubtitleCue(2_100L, 3_000L, "Line 2", "第二句", isProvisional = false)))

        assertEquals("Line 2", cache.activeCueAt(2_500L)?.originalText)
        assertNull(cache.activeCueAt(3_000L))
        assertEquals(
            listOf("Line 1", "Line 2"),
            cache.recentCommittedBefore(positionMs = 3_200L, limit = 3).map { it.originalText },
        )
        assertEquals(3, cache.committedCount())
    }

    @Test
    fun lateTranslationsPreserveCurrentTimingAndSource() {
        val cache = LiveSubtitleTimelineCache()
        val cue = LiveSubtitleCue(1_000L, 2_000L, "source")
        cache.upsertCues(listOf(cue.copy(endMs = 1_800L)))
        assertEquals(1, cache.applyTranslations(listOf(cue.copy(translatedText = "译文"))))
        assertEquals(1_800L, cache.snapshotCommittedCues().single().endMs)
        cache.upsertCues(listOf(cue.copy(endMs = 1_900L)))
        assertEquals("译文", cache.snapshotCommittedCues().single().translatedText)
        assertEquals(0, cache.applyTranslations(listOf(cue.copy(originalText = "other", translatedText = "错误"))))
    }

    @Test
    fun recentCueWithin_lingersOnlyAfterCueEndsAndBeforeNextCueActivates() {
        val cache = LiveSubtitleTimelineCache()
        cache.upsertCues(
            listOf(
                LiveSubtitleCue(1_000L, 2_000L, "First"),
                LiveSubtitleCue(4_500L, 5_500L, "Second"),
            ),
        )

        // While First is active, recentCueWithin returns null.
        assertNull(cache.recentCueWithin(1_500L, lingerMs = 1_800L))
        // Immediately after First ends, First lingers.
        assertEquals("First", cache.recentCueWithin(2_000L, lingerMs = 1_800L)?.originalText)
        assertEquals("First", cache.recentCueWithin(3_800L, lingerMs = 1_800L)?.originalText)
        // Past linger window, returns null.
        assertNull(cache.recentCueWithin(3_801L, lingerMs = 1_800L))
        // When Second becomes active, returns null.
        assertNull(cache.recentCueWithin(4_600L, lingerMs = 1_800L))
        // After Second ends, Second lingers.
        assertEquals("Second", cache.recentCueWithin(6_000L, lingerMs = 1_800L)?.originalText)
    }
}
