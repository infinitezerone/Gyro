package dev.gyro.core.playback.session

import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTrackPreferenceHolderTest {

    @Test
    fun resolveTrackId_prefersExactLanguageAndTitleMatch() {
        val holder = SessionTrackPreferenceHolder()
        val ep1Tracks = listOf(
            TrackInfo(1, TrackType.AUDIO, "English", "eng", isSelected = false),
            TrackInfo(2, TrackType.AUDIO, "Japanese (Commentary)", "jpn", isSelected = true),
            TrackInfo(3, TrackType.AUDIO, "Japanese", "jpn", isSelected = false),
        )
        holder.recordSelection(TrackType.AUDIO, 2, ep1Tracks, "file:///ep1.mkv")
        assertTrue(holder.hasPreferences())

        val ep2Tracks = listOf(
            TrackInfo(10, TrackType.AUDIO, "Japanese", "jpn", isSelected = true),
            TrackInfo(11, TrackType.AUDIO, "Japanese (Commentary)", "jpn", isSelected = false),
        )
        assertEquals(11, holder.resolveTrackId(TrackType.AUDIO, ep2Tracks, "file:///ep2.mkv"))
    }

    @Test
    fun resolveTrackId_fallsBackToLanguageOrTitleAndSkipsAlreadySelected() {
        val holder = SessionTrackPreferenceHolder()
        val ep1Tracks = listOf(
            TrackInfo(1, TrackType.SUBTITLE, "简日双语", "chi", isSelected = true),
        )
        holder.recordSelection(TrackType.SUBTITLE, 1, ep1Tracks, "file:///ep1.mkv")

        // Same language but different title -> matches by language.
        val ep2Tracks = listOf(
            TrackInfo(2, TrackType.SUBTITLE, "English", "eng", isSelected = true),
            TrackInfo(3, TrackType.SUBTITLE, "简体中文", "CHI", isSelected = false),
        )
        assertEquals(3, holder.resolveTrackId(TrackType.SUBTITLE, ep2Tracks, "file:///ep2.mkv"))

        // Already selected -> no-op (null).
        val ep3Tracks = listOf(
            TrackInfo(4, TrackType.SUBTITLE, "简体中文", "chi", isSelected = true),
        )
        assertNull(holder.resolveTrackId(TrackType.SUBTITLE, ep3Tracks, "file:///ep3.mkv"))
    }

    @Test
    fun resolveTrackId_carriesOverSubtitleDisabledAndClearsOnSessionEnd() {
        val holder = SessionTrackPreferenceHolder()
        holder.recordSelection(TrackType.SUBTITLE, -1, emptyList(), "file:///ep1.mkv")

        val ep2Tracks = listOf(
            TrackInfo(1, TrackType.SUBTITLE, "Chinese", "chi", isSelected = true),
        )
        assertEquals(-1, holder.resolveTrackId(TrackType.SUBTITLE, ep2Tracks, "file:///ep2.mkv"))

        holder.clear()
        assertFalse(holder.hasPreferences())
        assertNull(holder.resolveTrackId(TrackType.SUBTITLE, ep2Tracks, "file:///ep2.mkv"))
    }

    @Test
    fun resolveTrackId_carriesOverSubtitleDisabledZeroFromUi() {
        val holder = SessionTrackPreferenceHolder()
        holder.recordSelection(TrackType.SUBTITLE, 0, emptyList(), "file:///ep1.mkv")

        val ep2Tracks = listOf(
            TrackInfo(1, TrackType.SUBTITLE, "Chinese", "chi", isSelected = true),
        )
        assertEquals(-1, holder.resolveTrackId(TrackType.SUBTITLE, ep2Tracks, "file:///ep2.mkv"))
    }
}
