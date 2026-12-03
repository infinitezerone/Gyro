package dev.gyro.core.common.subtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleQueryParserTest {

    @Test
    fun parse_animeFansubFilename_extractsTitleEpisodeAndReleaseGroup() {
        val parsed = SubtitleQueryParser.parse(
            "[VCB-Studio] Frieren - 05 [Ma10p_1080p][x265_flac].mkv",
        )
        assertEquals("Frieren E05", parsed.searchQuery)
        assertEquals("Frieren", parsed.title)
        assertNull(parsed.season)
        assertEquals(5, parsed.episode)
        assertTrue("vcb-studio" in parsed.releaseTokens)
    }

    @Test
    fun parse_movieSceneRelease_stripsTechNoiseAndKeepsGroupToken() {
        val parsed = SubtitleQueryParser.parse(
            "Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.H.265-FLUX.mkv",
        )
        assertEquals("Dune Part Two", parsed.searchQuery)
        assertNull(parsed.episode)
        assertTrue("web-dl" in parsed.releaseTokens)
        assertTrue("flux" in parsed.releaseTokens)
    }

    @Test
    fun parse_tvSeriesSeasonEpisode_formatsCanonicalSxxExx() {
        val parsed = SubtitleQueryParser.parse(
            "Breaking.Bad.S01E05.720p.BluRay.x264.mkv",
        )
        assertEquals("Breaking Bad S01E05", parsed.searchQuery)
        assertEquals(1, parsed.season)
        assertEquals(5, parsed.episode)
        assertTrue("bluray" in parsed.releaseTokens)
    }

    @Test
    fun parse_plainCjkTitle_stripsExtensionOnly() {
        val parsed = SubtitleQueryParser.parse("千与千寻.mp4")
        assertEquals("千与千寻", parsed.searchQuery)
        assertNull(parsed.episode)
    }

    @Test
    fun parse_allBracketedFansubFilename_extractsShowTitleAndEpisode() {
        val parsed = SubtitleQueryParser.parse(
            "[UHA-WINGS][FX Senshi Kurumi-chan][04][1080p HEVC][CHS_JP&CHT_JP].mkv",
        )
        assertEquals("FX Senshi Kurumi-chan E04", parsed.searchQuery)
        assertEquals("FX Senshi Kurumi-chan", parsed.title)
        assertEquals(4, parsed.episode)
        assertTrue("uha-wings" in parsed.releaseTokens)
    }
}
