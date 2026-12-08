package dev.gyro.feature.history

import dev.gyro.core.domain.media.filterAccessibleHistory
import dev.gyro.core.model.PlaybackProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibleHistoryFilterTest {

    private fun progress(uri: String) = PlaybackProgress(
        uriString = uri,
        positionMs = 10_000L,
        durationMs = 100_000L,
        lastPlayedTimestamp = 1L,
        title = "Sample",
    )

    @Test
    fun filterAccessibleHistory_keepsRemoteAndHidesRevokedMediaStore() {
        val mediaUri = "content://media/external/video/media/42"
        val smbUri = "gyrosmb://nas/movies/a.mkv"
        val httpUri = "https://example.com/live.m3u8"
        val tempUri = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fclip.mp4"

        val result = filterAccessibleHistory(
            history = listOf(progress(mediaUri), progress(smbUri), progress(httpUri), progress(tempUri)),
            hasMediaPermission = false,
            hasCustomFolders = false,
            visibleLibraryUris = emptySet(),
        )

        assertEquals(listOf(smbUri, httpUri), result.map { it.uriString })
    }

    @Test
    fun filterAccessibleHistory_filtersDeselectedPartialVideosAndRestoresVisibleOnes() {
        val selectedUri = "content://media/external/video/media/1"
        val deselectedUri = "content://media/external/video/media/2"
        val safUri = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/1.mp4"

        val result = filterAccessibleHistory(
            history = listOf(progress(selectedUri), progress(deselectedUri), progress(safUri)),
            hasMediaPermission = true,
            hasCustomFolders = true,
            visibleLibraryUris = setOf(selectedUri, safUri),
        )

        assertEquals(listOf(selectedUri, safUri), result.map { it.uriString })
    }
}
