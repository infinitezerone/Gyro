package dev.gyro.feature.player

import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoMediaItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDownloadEligibilityTest {

    private fun item(uri: String) = VideoMediaItem(
        id = 1L,
        uriString = uri,
        displayName = "Demo",
        durationMs = 0L,
        sizeBytes = 0L,
        width = 0,
        height = 0,
        dateModified = 0L,
        folderName = "",
    )

    @Test
    fun httpDirectFilesAndHlsM3u8AreEligible_butGenericM3uAndDashAreNot() {
        assertTrue(isDownloadablePlaybackItem(item("https://example.test/video.mp4")))
        assertTrue(isDownloadablePlaybackItem(item("https://example.test/vod/index.m3u8")))
        assertFalse(isDownloadablePlaybackItem(item("https://example.test/list.m3u")))
        assertFalse(isDownloadablePlaybackItem(item("https://example.test/manifest.mpd")))
        assertFalse(isDownloadablePlaybackItem(null))
    }

    @Test
    fun remoteVideoIsEligibleButDirectoryAndLocalAreNot() {
        assertTrue(
            isDownloadablePlaybackItem(
                item(RemoteUri.build(RemoteSourceType.WEBDAV, "nas", "/Movies/demo.mkv"))
            )
        )
        assertFalse(
            isDownloadablePlaybackItem(
                item(RemoteUri.build(RemoteSourceType.WEBDAV, "nas", "/Movies"))
            )
        )
        assertFalse(isDownloadablePlaybackItem(item("content://media/external/video/1")))
        assertFalse(isDownloadablePlaybackItem(item("file:///storage/demo.mp4")))
    }
}

