package dev.gyro.engine

import dev.gyro.core.model.EmbeddedSubtitleTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedSubtitleTrackParserTest {

    @Test
    fun parsesMultipleTracksWithOptionalMetadata() {
        val raw = "0\tass\tchi\tSimplified Chinese\n1\tsrt\teng\t\n2\ttext\t\tCommentary\n"
        val tracks = parseTextSubtitleTrackList(raw)

        assertEquals(
            listOf(
                EmbeddedSubtitleTrack(0, "ass", "chi", "Simplified Chinese"),
                EmbeddedSubtitleTrack(1, "srt", "eng", null),
                EmbeddedSubtitleTrack(2, "text", null, "Commentary"),
            ),
            tracks,
        )
        assertTrue(tracks[0].isStyledAss)
        assertFalse(tracks[1].isStyledAss)
    }

    @Test
    fun ignoresMalformedAndBlankLines() {
        val raw = "\n\nbad_line\nabc\tass\tchi\tTitle\n"
        assertTrue(parseTextSubtitleTrackList(raw).isEmpty())
    }
}
