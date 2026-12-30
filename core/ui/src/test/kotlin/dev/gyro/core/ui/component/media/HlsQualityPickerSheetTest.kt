package dev.gyro.core.ui.component.media

import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.HlsVariant
import org.junit.Assert.assertEquals
import org.junit.Test

class HlsQualityPickerSheetTest {

    @Test
    fun collapseHlsDownloadVariants_preservesDistinctAudioLabelsAndDeduplicatesSameAudio() {
        val v1080StereoHi = resolved("https://example.test/1080-stereo-hi.m3u8", 6_000_000L, "AAC 2.0")
        val v1080StereoLo = resolved("https://example.test/1080-stereo-lo.m3u8", 4_000_000L, "aac 2.0")
        val v1080Surround = resolved("https://example.test/1080-51.m3u8", 6_500_000L, "EAC3 5.1")

        val collapsed = collapseHlsDownloadVariants(
            listOf(v1080StereoHi, v1080StereoLo, v1080Surround),
        )

        assertEquals(
            listOf(v1080StereoHi, v1080Surround),
            collapsed,
        )
    }

    private fun resolved(
        url: String,
        bandwidth: Long,
        audioLabel: String?,
    ): HlsResolvedVariant = HlsResolvedVariant(
        variant = HlsVariant(
            url = url,
            bandwidth = bandwidth,
            width = 1920,
            height = 1080,
            frameRate = 30.0,
            codecs = "avc1.640028,mp4a.40.2",
        ),
        durationSec = 120.0,
        estimatedBytes = 90_000_000L,
        hasFmp4 = false,
        hasSeparateTracks = audioLabel != null,
        audioLabel = audioLabel,
    )
}
