package dev.gyro.feature.player.component

import android.net.TestUri
import dev.gyro.core.playback.model.NetworkErrorKind
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerBufferingMetricsTest {

    @Test
    fun `formatBufferingPercent returns null outside 1 to 99`() {
        assertNull(formatBufferingPercent(0))
        assertNull(formatBufferingPercent(100))
        assertNull(formatBufferingPercent(-5))
    }

    @Test
    fun `formatBufferingPercent formats percentage inside 1 to 99`() {
        assertEquals("5%", formatBufferingPercent(5))
        assertEquals("45%", formatBufferingPercent(45))
    }

    @Test
    fun `formatBufferingSpeed returns null when speed is non-positive`() {
        assertNull(formatBufferingSpeed(0L))
        assertNull(formatBufferingSpeed(-1L))
    }

    @Test
    fun `formatBufferingSpeed formats bytes kilobytes and megabytes`() {
        assertEquals("512 B/s", formatBufferingSpeed(512L))
        assertEquals("512 KB/s", formatBufferingSpeed(512L * 1024L))
        assertEquals("3.5 MB/s", formatBufferingSpeed(3_670_016L))
    }

    @Test
    fun `shouldOfferSoftwareRetry offers switch on non-source failures under hardware decoding`() {
        assertTrue(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.DemuxError("failed"),
                hwdecCurrent = "",
                hwdecRequested = "mediacodec,mediacodec-copy",
                defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
            )
        )
        assertTrue(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.UnsupportedFormat("unknown format"),
                hwdecCurrent = "mediacodec",
                hwdecRequested = "mediacodec",
                defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
            )
        )
        assertTrue(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.Unknown,
                hwdecCurrent = "none",
                hwdecRequested = "mediacodec-copy",
                defaultHwdecMode = HwdecMode.HARDWARE_COPY,
            )
        )
    }

    @Test
    fun `shouldOfferSoftwareRetry hides switch for network and non-decoder terminal errors`() {
        listOf(
            PlaybackFailureReason.NetworkError(NetworkErrorKind.SSL, "SSL connect error"),
            PlaybackFailureReason.NothingToPlay("no streams"),
            PlaybackFailureReason.AudioOutputFailed("ao init failed"),
            PlaybackFailureReason.VideoOutputFailed("vo init failed"),
        ).forEach { reason ->
            assertFalse(
                shouldOfferSoftwareRetry(
                    hasActiveUri = true,
                    failureReason = reason,
                    hwdecCurrent = "mediacodec",
                    hwdecRequested = "mediacodec",
                    defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
                )
            )
        }
    }

    @Test
    fun `shouldOfferSoftwareRetry hides switch for missing files, permission errors, or software mode`() {
        assertFalse(
            shouldOfferSoftwareRetry(
                hasActiveUri = false,
                failureReason = PlaybackFailureReason.DemuxError("failed"),
                hwdecCurrent = "mediacodec",
                hwdecRequested = "mediacodec",
                defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
            )
        )
        assertFalse(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.FileNotFound(TestUri("file:///missing.mp4")),
                hwdecCurrent = "mediacodec",
                hwdecRequested = "mediacodec",
                defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
            )
        )
        assertFalse(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.PermissionDenied(TestUri("file:///denied.mp4")),
                hwdecCurrent = "mediacodec",
                hwdecRequested = "mediacodec",
                defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
            )
        )
        assertFalse(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.DemuxError("failed"),
                hwdecCurrent = "no",
                hwdecRequested = "mediacodec",
                defaultHwdecMode = HwdecMode.HARDWARE_DIRECT,
            )
        )
        assertFalse(
            shouldOfferSoftwareRetry(
                hasActiveUri = true,
                failureReason = PlaybackFailureReason.DemuxError("failed"),
                hwdecCurrent = "",
                hwdecRequested = "",
                defaultHwdecMode = HwdecMode.SOFTWARE,
            )
        )
    }
}
