package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFileTypesTest {

    @Test
    fun isMatchingSubtitle_supportsCommonSeparatorsAndRejectsPrefixCollisions() {
        val base = SubtitleFileTypes.videoBaseName("Dune.Part.Two.2024.mkv")

        assertTrue(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024.srt", base))
        assertTrue(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024.chs.ass", base))
        assertTrue(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024_eng.vtt", base))
        assertTrue(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024-zh.srt", base))
        assertTrue(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024 [简中].ass", base))
        assertTrue(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024 (CHT).ssa", base))

        assertFalse(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.20242.srt", base))
        assertFalse(SubtitleFileTypes.isMatchingSubtitle("Dune.Part.Two.2024.txt", base))
    }

    @Test
    fun isSubtitleSubdirectory_matchesSubsAndSubtitlesCaseInsensitively() {
        assertTrue(SubtitleFileTypes.isSubtitleSubdirectory("Subs"))
        assertTrue(SubtitleFileTypes.isSubtitleSubdirectory("subtitles"))
        assertFalse(SubtitleFileTypes.isSubtitleSubdirectory("Extras"))
    }

    @Test
    fun companionPriorityComparator_prefersChineseThenExactThenAssWithoutFalsePositives() {
        val candidates = listOf(
            "movie.scene.srt",
            "movie.eng.ass",
            "movie.srt",
            "movie.ass",
            "movie.chs.srt",
            "movie.cht.ass",
        )
        val sorted = candidates.sortedWith(SubtitleFileTypes.companionPriorityComparator("movie"))

        assertEquals(
            listOf(
                "movie.cht.ass",
                "movie.chs.srt",
                "movie.ass",
                "movie.srt",
                "movie.eng.ass",
                "movie.scene.srt",
            ),
            sorted,
        )
    }
}
