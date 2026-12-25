package dev.gyro.feature.playlist

import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionDownloadEligibilityTest {

    private fun item(
        uri: String,
        title: String = "Video",
        isFolder: Boolean = false,
    ) = FavoriteNode(
        id = "item",
        parentId = "folder",
        isFolder = isFolder,
        title = title,
        targetUri = uri,
        createdAtEpochMs = 1L,
    )

    @Test
    fun directHttpFileAndHlsM3u8AreDownloadable_butGenericM3uAndDashAreNot() {
        assertTrue(item("https://example.test/video.mp4?token=abc").isDownloadableCollectionItem())
        assertTrue(item("https://example.test/vod/index.m3u8?token=abc").isDownloadableCollectionItem())
        assertFalse(item("https://example.test/list.m3u").isDownloadableCollectionItem())
        assertFalse(item("https://example.test/manifest.mpd").isDownloadableCollectionItem())
    }

    @Test
    fun remoteVideoFileIsDownloadable_butDirectoryAndLocalFileAreNot() {
        assertTrue(item(RemoteUri.build(RemoteSourceType.WEBDAV, "nas", "/Movies/demo.mkv")).isDownloadableCollectionItem())
        assertFalse(item(RemoteUri.build(RemoteSourceType.WEBDAV, "nas", "/Movies")).isDownloadableCollectionItem())
        assertFalse(item("content://media/external/video/1").isDownloadableCollectionItem())
        assertFalse(item("https://example.test/video.mp4", isFolder = true).isDownloadableCollectionItem())
    }
}

