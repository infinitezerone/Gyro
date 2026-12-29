package dev.gyro.feature.player

import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddedSubtitleExportTest {

    @Test
    fun stripsVideoExtensionAndAppendsLanguageAndExtension() {
        assertEquals(
            "Inception.2010.zh.ass",
            buildEmbeddedSubtitleExportFilename(
                mediaTitle = "Inception.2010.mkv",
                trackLang = "ZH",
                trackTitle = "Simplified Chinese",
                extension = "ass",
            ),
        )
    }

    @Test
    fun fallsBackToSanitizedTrackTitleWhenLanguageMissing() {
        assertEquals(
            "Movie_01.English_SDH.srt",
            buildEmbeddedSubtitleExportFilename(
                mediaTitle = "Movie:01.mp4",
                trackLang = null,
                trackTitle = "English/SDH",
                extension = ".srt",
            ),
        )
    }

    @Test
    fun usesDefaultBaseWhenMediaTitleBlank() {
        assertEquals(
            "subtitle.srt",
            buildEmbeddedSubtitleExportFilename(
                mediaTitle = "   ",
                trackLang = null,
                trackTitle = null,
                extension = "srt",
            ),
        )
    }
}
