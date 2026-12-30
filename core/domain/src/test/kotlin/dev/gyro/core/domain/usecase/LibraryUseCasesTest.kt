package dev.gyro.core.domain.usecase

import android.net.Uri
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.media.MediaFeedQueryState
import dev.gyro.core.domain.media.filterAccessibleHistory
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortField
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.rules.MockUriRule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryUseCasesTest {

    @get:Rule
    val mockUriRule = MockUriRule()

    private val publicItem = video(1L, "visible.mp4", "ms:Movies/Public", "Public", 200L)
    private val secretItem = video(2L, "secret.mp4", "ms:Movies/Secret", "Secret", 100L)

    @Test
    fun videoSortOrderExposesFieldDirectionAndMediaSort() {
        assertEquals(VideoSortField.DATE_MODIFIED, VideoSortOrder.DATE_MODIFIED_DESC.field)
        assertEquals(VideoSortField.NAME, VideoSortOrder.NAME_ASC.field)
        assertEquals(VideoSortField.SIZE, VideoSortOrder.SIZE_DESC.field)
        assertEquals(VideoSortField.DURATION, VideoSortOrder.DURATION_ASC.field)
        assertTrue(VideoSortOrder.NAME_ASC.isAscending)
        assertFalse(VideoSortOrder.SIZE_DESC.isAscending)
        assertEquals(VideoSortOrder.DATE_MODIFIED_ASC, VideoSortOrder.DATE_MODIFIED_DESC.toggleDirection())
        assertEquals(VideoSortOrder.NAME_DESC, VideoSortOrder.NAME_ASC.toggleDirection())
        assertEquals(VideoSortOrder.SIZE_ASC, VideoSortOrder.SIZE_DESC.toggleDirection())
        assertEquals(VideoSortOrder.DURATION_DESC, VideoSortOrder.DURATION_ASC.toggleDirection())
        assertEquals(VideoSortField.NAME.defaultOrder(), VideoSortOrder.NAME_ASC)
        VideoSortOrder.entries.forEach { order ->
            assertEquals(order.name, order.toMediaSort().name)
        }
        assertEquals(0, MediaFeedState.Loading.rawVideoCount)
        val ready = MediaFeedState.Ready(rawVideos = listOf(publicItem), filteredVideos = listOf(publicItem))
        assertEquals(1, ready.rawVideoCount)
        assertEquals("content://media/1", publicItem.contentUri.toString())
    }

    @Test
    fun observeMediaFeedPagesSortsAndDropsStaleFolderSelection() = runTest {
        val media = FakeMediaRepo(listOf(publicItem, secretItem))
        val history = mockk<PlaybackHistoryRepository>()
        every { history.progressMap } returns MutableStateFlow(emptyMap())
        val folders = mockk<CustomFolderRepository>()
        every { folders.savedFolderUris } returns MutableStateFlow(emptySet())
        val useCase = ObserveMediaFeedUseCase(media, folders, history)

        val loading = useCase(flowOf(MediaFeedQuery()), includeFolderSummaries = true)
            .first { it is MediaFeedState.Ready } as MediaFeedState.Ready
        assertEquals(listOf("visible.mp4", "secret.mp4"), loading.filteredVideos.map { it.displayName })
        assertEquals(2, loading.totalCount)
        assertFalse(loading.hasMore)
        assertEquals(2, loading.folderSummaries.size)

        val named = useCase(
            flowOf(
                MediaFeedQuery(
                    selectedFolder = FolderId("missing"),
                    searchQuery = "vis",
                    sortOrder = VideoSortOrder.NAME_ASC,
                ),
            ),
            includeFolderSummaries = false,
        ).first { it is MediaFeedState.Ready } as MediaFeedState.Ready
        assertEquals(listOf("visible.mp4"), named.filteredVideos.map { it.displayName })
        assertNull(named.effectiveSelectedFolder)
        assertTrue(named.folderSummaries.isEmpty())
    }

    @Test
    fun observeMediaFeedDerivesRootTotalFromFolderSummariesToAvoidTornAllVideosFrame() = runTest {
        val countFlow = MutableStateFlow(5)
        val summariesFlow = MutableStateFlow<List<MediaFolderSummary>>(emptyList())
        val media = object : MediaRepository {
            override suspend fun getVideos(): List<VideoMediaItem> = emptyList()
            override suspend fun getDisplayName(uri: Uri): String? = null
            override fun observeHasSynced(): Flow<Boolean> = flowOf(true)
            override fun observeFolderIds(): Flow<List<FolderId>> = flowOf(listOf(publicItem.typedFolderId))
            override fun observeFolderSummaries(): Flow<List<MediaFolderSummary>> = summariesFlow
            override fun observeFiltered(
                folder: FolderId?,
                search: String,
                sort: MediaSort,
                limit: Int,
                offset: Int,
                excludedFolders: Set<FolderId>,
            ): Flow<List<VideoMediaItem>> = flowOf(listOf(publicItem))
            override fun observeFilteredCount(
                folder: FolderId?,
                search: String,
                excludedFolders: Set<FolderId>,
            ): Flow<Int> = countFlow
        }
        val folders = mockk<CustomFolderRepository>()
        every { folders.savedFolderUris } returns flowOf(emptySet())
        val history = mockk<PlaybackHistoryRepository>()
        every { history.progressMap } returns flowOf(emptyMap())

        val useCase = ObserveMediaFeedUseCase(media, folders, history)
        val initialReady = useCase(flowOf(MediaFeedQuery()), includeFolderSummaries = true)
            .first { it is MediaFeedState.Ready } as MediaFeedState.Ready
        assertEquals(0, initialReady.totalCount)
        assertTrue(initialReady.folderSummaries.isEmpty())
    }

    @Test
    fun getPlaybackQueueReusesReadyFeedAndHonorsHiddenFolders() = runTest {
        val media = FakeMediaRepo(listOf(publicItem, secretItem)).apply { ensureLoaded() }
        val settings = mockk<SettingsRepository>()
        every { settings.settings } returns flowOf(
            UserSettings(hiddenFolders = setOf(FolderId("ms:Movies/Secret"))),
        )
        val useCase = GetPlaybackQueueUseCase(media, settings)
        val ready = MediaFeedState.Ready(
            filteredVideos = listOf(publicItem),
            folders = listOf(FolderId("ms:Movies/Public")),
            totalCount = 1,
            hasMore = false,
            sortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
        )

        assertEquals(
            listOf("visible.mp4"),
            useCase(null, "", VideoSortOrder.DATE_MODIFIED_DESC, ready).map { it.displayName },
        )
        assertEquals(
            listOf("visible.mp4"),
            useCase(null, "", VideoSortOrder.DATE_MODIFIED_DESC, ready.copy(hasMore = true))
                .map { it.displayName },
        )
        assertEquals(
            listOf("secret.mp4"),
            useCase(
                FolderId("ms:Movies/Secret"),
                "",
                VideoSortOrder.DATE_MODIFIED_DESC,
                ready.copy(
                    folders = listOf(FolderId("ms:Movies/Public"), FolderId("ms:Movies/Secret")),
                    hasMore = true,
                ),
            ).map { it.displayName },
        )
    }

    @Test
    fun manageMediaItemActionsReturnsStructuredDeleteAndFavoriteOutcomes() = runTest {
        val media = FakeMediaRepo(emptyList()).apply {
            deleteResult = MediaDeleteResult.Deleted
        }
        val folder = FavoriteNode("col-1", null, true, "Top Picks", createdAtEpochMs = 1L)
        val favorites = FakeFavoritesRepo(folder)
        val useCase = ManageMediaItemActionsUseCase(media, favorites)

        assertEquals(MediaItemActionOutcome.Deleted("visible.mp4"), useCase.deleteVideo(publicItem))
        media.deleteResult = MediaDeleteResult.Failed("denied")
        assertEquals(MediaItemActionOutcome.DeleteFailed("denied"), useCase.deleteVideo(publicItem))
        assertEquals(
            MediaItemActionOutcome.AddedToFavorite("Top Picks"),
            useCase.addFavorite(publicItem.uriString, "Visible", "col-1", listOf(folder)),
        )
        assertEquals(
            MediaItemActionOutcome.AddedToFavorite("Watchlist"),
            useCase.addFavoriteToNewFolder(publicItem.uriString, "Visible", "Watchlist"),
        )
    }

    @Test
    fun filterAccessibleHistoryKeepsRemoteAndVisibleLocalRecords() {
        val history = listOf(
            progress("https://cdn.example.com/a.mp4"),
            progress("content://media/external/video/1"),
            progress("content://com.android.externalstorage.documents/tree/primary%3AMovies/document/1"),
            progress("file:///storage/emulated/0/Movies/a.mp4"),
        )
        val visible = setOf(
            "content://media/external/video/1",
            "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/1",
            "file:///storage/emulated/0/Movies/a.mp4",
        )
        assertEquals(
            history.map { it.uriString },
            filterAccessibleHistory(history, true, true, visible).map { it.uriString },
        )
        assertEquals(
            listOf("https://cdn.example.com/a.mp4"),
            filterAccessibleHistory(history, false, false, visible).map { it.uriString },
        )
        assertEquals(
            history.map { it.uriString },
            filterAccessibleHistory(history, true, true, null).map { it.uriString },
        )
    }

    @Test
    fun mediaFeedQueryStateTracksFolderSearchSortAndPaging() = runTest {
        val settings = mockk<SettingsRepository>()
        every { settings.settings } returns flowOf(UserSettings())
        val permission = MutableStateFlow(MediaPermissionState())
        val state = MediaFeedQueryState(
            scope = backgroundScope,
            settingsRepository = settings,
            mediaPermission = permission,
            persistedSortOrder = flowOf(VideoSortOrder.NAME_ASC),
        )

        state.selectFolder(FolderId("ms:Movies/Public"))
        state.setSearchQuery("vis")
        state.setSortOrder(VideoSortOrder.SIZE_DESC)
        state.loadMore()
        state.refresh()
        val query = state.flow.first { it.searchQuery == "vis" && it.loadedPages >= 1 }
        assertEquals(FolderId("ms:Movies/Public"), query.selectedFolder)
        assertEquals(VideoSortOrder.NAME_ASC, query.sortOrder)
        assertEquals(1, state.current.refreshVersion)
        state.resetPages()
        state.setSearchQuery("secret", resetPages = false)
        assertEquals("secret", state.current.searchQuery)
    }

    private fun video(
        id: Long,
        name: String,
        folderKey: String,
        folderName: String,
        modified: Long,
    ) = VideoMediaItem(
        id = id,
        uriString = "content://media/$id",
        displayName = name,
        durationMs = 10_000L,
        sizeBytes = 100L,
        width = 1920,
        height = 1080,
        dateModified = modified,
        folderName = folderName,
        folderKey = folderKey,
        mimeType = "video/mp4",
    )

    private fun progress(uri: String) = PlaybackProgress(
        uriString = uri,
        positionMs = 1_000L,
        durationMs = 10_000L,
        lastPlayedTimestamp = 1L,
    )

    private class FakeMediaRepo(
        initial: List<VideoMediaItem>,
    ) : MediaRepository {
        private val cached = MutableStateFlow<List<VideoMediaItem>?>(null)
        private val videos = initial
        var deleteResult: MediaDeleteResult = MediaDeleteResult.Deleted

        override suspend fun getVideos(): List<VideoMediaItem> = videos
        override suspend fun getDisplayName(uri: Uri): String? = "Fake"
        override fun observeVideos(): StateFlow<List<VideoMediaItem>?> = cached
        override fun ensureLoaded() {
            if (cached.value == null) cached.value = videos
        }
        override fun requestRefresh() {
            cached.value = videos
        }
        override fun observeFolderIds(): Flow<List<FolderId>> = cached.map { rows ->
            rows.orEmpty().map { it.typedFolderId }.distinct()
        }
        override fun observeFolderSummaries(): Flow<List<MediaFolderSummary>> = cached.map { rows ->
            rows.orEmpty().groupBy { it.typedFolderId }.map { (folderId, items) ->
                MediaFolderSummary(
                    folderId = folderId,
                    folderName = items.first().folderName,
                    videoCount = items.size,
                    totalSizeBytes = items.sumOf { it.sizeBytes },
                    latestModified = items.maxOf { it.dateModified },
                    previewUriString = items.first().uriString,
                )
            }
        }
        override fun observeFiltered(
            folder: FolderId?,
            search: String,
            sort: MediaSort,
            limit: Int,
            offset: Int,
            excludedFolders: Set<FolderId>,
        ): Flow<List<VideoMediaItem>> = cached.map { rows ->
            rows.orEmpty()
                .filter { video ->
                    (folder == null || video.typedFolderId == folder) &&
                        (folder != null || video.typedFolderId !in excludedFolders) &&
                        (search.isEmpty() || video.displayName.contains(search, ignoreCase = true))
                }
                .let { if (limit >= 0) it.take(limit) else it }
        }
        override suspend fun getFiltered(
            folder: FolderId?,
            search: String,
            sort: MediaSort,
            limit: Int,
            excludedFolders: Set<FolderId>,
        ): List<VideoMediaItem> = observeFiltered(folder, search, sort, limit, 0, excludedFolders).first()
        override fun observeFilteredCount(
            folder: FolderId?,
            search: String,
            excludedFolders: Set<FolderId>,
        ): Flow<Int> = observeFiltered(folder, search, MediaSort.DATE_MODIFIED_DESC, -1, 0, excludedFolders)
            .map { it.size }
        override suspend fun deleteVideo(uri: Uri): MediaDeleteResult = deleteResult
    }

    private class FakeFavoritesRepo(
        private val folder: FavoriteNode,
    ) : FavoritesRepository {
        override fun observeChildren(parentId: String?) = flowOf(emptyList<FavoriteNode>())
        override fun observeNode(id: String) = flowOf(folder.takeIf { it.id == id })
        override fun observeAll() = flowOf(listOf(folder))
        override suspend fun getNode(id: String) = folder.takeIf { it.id == id }
        override suspend fun createFolder(parentId: String?, title: String) =
            FavoriteNode("col-new", parentId, true, title, createdAtEpochMs = 2L)
        override suspend fun addItem(parentId: String?, targetUri: String, title: String) =
            FavoriteNode("item-1", parentId, false, title, targetUri, 3L)
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun move(id: String, newParentId: String?) = Unit
        override suspend fun delete(id: String) = Unit
        override fun observeOverview(): Flow<FavoritesOverview> = flowOf(FavoritesOverview(1, 0))
    }
}
