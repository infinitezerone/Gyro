package dev.gyro.feature.player.component.sheet.common

import dev.gyro.engine.model.EditionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditionDisplayFormatterTest {

    @Test
    fun formatsStandardMpvHlsMbps1080pTitle() {
        val info = formatEditionDisplay(
            EditionInfo(
                id = 0,
                title = "Bitrate: 5.200 Mbps (h264 1920x1080 30.000 fps) (aac 2ch 48000 Hz)",
                isSelected = true,
            )
        )
        assertEquals("1080P", info.shortLabel)
        assertEquals("1080P", info.primaryLabel)
        assertEquals("5.2 Mbps · H.264 · 30 fps", info.subtitle)
        assertEquals(1080, info.sortResolution)
        assertEquals(5200.0, info.sortBitrateKbps, 0.01)
    }

    @Test
    fun formatsStandardMpvHlsKbps360pTitle() {
        val info = formatEditionDisplay(
            EditionInfo(
                id = 1,
                title = "Bitrate: 800 kbps (h264 640x360 25.000 fps)",
            )
        )
        assertEquals("360P", info.shortLabel)
        assertEquals("360P", info.primaryLabel)
        assertEquals("800 kbps · H.264 · 25 fps", info.subtitle)
        assertEquals(360, info.sortResolution)
        assertEquals(800.0, info.sortBitrateKbps, 0.01)
    }

    @Test
    fun appendsHighFpsBadgeFor60fpsAnd4k() {
        val fhd60 = formatEditionDisplay(
            EditionInfo(
                id = 0,
                title = "Bitrate: 8.500 Mbps (hevc 1920x1080 60.000 fps)",
            )
        )
        assertEquals("1080P60", fhd60.shortLabel)
        assertEquals("1080P60", fhd60.primaryLabel)
        assertEquals("8.5 Mbps · HEVC · 60 fps", fhd60.subtitle)

        val uhd60 = formatEditionDisplay(
            EditionInfo(
                id = 1,
                title = "Bitrate: 16.000 Mbps (av1 3840x2160 59.940 fps)",
            )
        )
        assertEquals("4K60", uhd60.shortLabel)
        assertEquals("4K60", uhd60.primaryLabel)
        assertEquals("16 Mbps · AV1 · 60 fps", uhd60.subtitle)
        assertEquals(2160, uhd60.sortResolution)
    }

    @Test
    fun usesShortEdgeForVerticalVideo() {
        val vertical = formatEditionDisplay(
            EditionInfo(
                id = 0,
                title = "Bitrate: 3.100 Mbps (h264 1080x1920 30.000 fps)",
            )
        )
        assertEquals("1080P", vertical.shortLabel)
        assertEquals("1080P", vertical.primaryLabel)
        assertEquals(1080, vertical.sortResolution)
    }

    @Test
    fun preservesNamedMkvEditionOrderAndText() {
        val editions = listOf(
            EditionInfo(id = 0, title = "Director's Cut", isSelected = true),
            EditionInfo(id = 1, title = "Theatrical Cut"),
        )
        val sorted = sortEditionsForDisplay(editions)
        assertEquals(listOf("Director's Cut", "Theatrical Cut"), sorted.map { it.primaryLabel })
        assertEquals(listOf("Director", "Theatric"), sorted.map { it.shortLabel })
        assertNull(sorted[0].subtitle)
        assertEquals(0, sorted[0].sortResolution)
    }

    @Test
    fun sortsNamedTvProgramWithResolutionCorrectly() {
        val info = formatEditionDisplay(
            EditionInfo(id = 0, title = "CCTV-1 HD (hevc 1920x1080 50.000 fps)")
        )
        assertEquals("CCTV-1 HD", info.primaryLabel)
        assertEquals("1080P50", info.shortLabel)
        assertEquals("1080P50 · HEVC · 50 fps", info.subtitle)
    }

    @Test
    fun sortsHlsVariantsDescendingByResolutionAndCollapsesSameTier() {
        val editions = listOf(
            EditionInfo(id = 0, title = "Bitrate: 800 kbps (h264 640x360 30.000 fps)"),
            EditionInfo(id = 1, title = "Bitrate: 4.000 Mbps (h264 1920x1080 30.000 fps)"),
            EditionInfo(id = 2, title = "Bitrate: 6.500 Mbps (h264 1920x1080 30.000 fps)"),
            EditionInfo(id = 3, title = "Bitrate: 2.000 Mbps (h264 1280x720 30.000 fps)"),
        )
        val sorted = sortEditionsForDisplay(editions)
        assertEquals(listOf(2, 3, 0), sorted.map { it.edition.id })
    }

    @Test
    fun currentEditionShortLabelReturnsNullWhenZeroOrOneEdition() {
        assertNull(currentEditionShortLabel(emptyList()))
        assertNull(
            currentEditionShortLabel(
                listOf(EditionInfo(id = 0, title = "1080p", isSelected = true))
            )
        )
        val multi = listOf(
            EditionInfo(id = 0, title = "Bitrate: 1.500 Mbps (h264 1280x720 30.000 fps)"),
            EditionInfo(id = 1, title = "Bitrate: 5.000 Mbps (h264 1920x1080 30.000 fps)", isSelected = true),
        )
        assertEquals("1080P", currentEditionShortLabel(multi))
    }

    @Test
    fun formatsBitrateOnlyVariant() {
        val mbps = formatEditionDisplay(EditionInfo(id = 0, title = "Bitrate: 5.200 Mbps"))
        assertEquals("5.2M", mbps.shortLabel)
        assertEquals("5.2 Mbps", mbps.primaryLabel)
        assertNull(mbps.subtitle)

        val kbps = formatEditionDisplay(EditionInfo(id = 1, title = "Bitrate: 800 kbps"))
        assertEquals("800K", kbps.shortLabel)
        assertEquals("800 kbps", kbps.primaryLabel)
    }

    @Test
    fun deduplicatesIdenticalEditionTitlesKeepingSelected() {
        val editions = listOf(
            EditionInfo(id = 0, title = "Bitrate: 6.000 Mbps (h264 1920x1080 60.000 fps)"),
            EditionInfo(id = 1, title = "Bitrate: 6.000 Mbps (h264 1920x1080 60.000 fps)", isSelected = true),
            EditionInfo(id = 2, title = "Bitrate: 3.000 Mbps (h264 1280x720 30.000 fps)"),
        )
        val sorted = sortEditionsForDisplay(editions)
        assertEquals(listOf(1, 2), sorted.map { it.edition.id })
    }

    @Test
    fun collapsesAudioOnlyCopiesAndKeepsCodecOrDynamicRangeDistinct() {
        val editions = listOf(
            EditionInfo(id = 0, title = "Bitrate: 7.970 Mbps (h264 1920x1080 60.000 fps) (aac 2ch 48000 Hz)"),
            EditionInfo(id = 1, title = "Bitrate: 8.190 Mbps (h264 1920x1080 60.000 fps) (ac3 6ch 48000 Hz)"),
            EditionInfo(id = 2, title = "Bitrate: 6.170 Mbps (h264 1920x1080 60.000 fps) (aac 2ch 48000 Hz)", isSelected = true),
            EditionInfo(id = 3, title = "Bitrate: 4.500 Mbps (hevc 1920x1080 60.000 fps)"),
            EditionInfo(id = 4, title = "Bitrate: 4.000 Mbps (hevc 1280x720 30.000 fps) HDR"),
            EditionInfo(id = 5, title = "Bitrate: 4.000 Mbps (hevc 1280x720 30.000 fps) SDR"),
        )
        val sorted = sortEditionsForDisplay(editions)
        // Selected 1080P60 H.264 wins over higher-bitrate siblings; HEVC and HDR/SDR stay separate.
        assertEquals(listOf(2, 3, 4, 5), sorted.map { it.edition.id })
        assertEquals("4 Mbps · HEVC · 30 fps · HDR", sorted[2].subtitle)
        assertEquals("4 Mbps · HEVC · 30 fps · SDR", sorted[3].subtitle)
    }

    @Test
    fun detectsUnparenthesizedCodecAndDolbyVision() {
        val info = formatEditionDisplay(EditionInfo(id = 0, title = "Bitrate: 12.000 Mbps dvh1 3840x2160 60.000 fps"))
        assertEquals("4K60", info.primaryLabel)
        assertEquals("12 Mbps · DV · 60 fps", info.subtitle)
    }
}
