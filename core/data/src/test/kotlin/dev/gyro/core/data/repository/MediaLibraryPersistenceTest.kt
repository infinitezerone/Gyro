package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.TestUri
import android.net.Uri
import android.provider.MediaStore
import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSource
import dev.gyro.core.database.entity.MediaSyncStateEntity
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.time.FakeGyroClock
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The library is persisted so a cold start never re-scans. These cases pin the three properties that
 * make that safe: the table renders without touching the provider, a sync writes only changed rows,
 * and a file that disappeared is soft-deleted rather than forgotten.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaLibraryPersistenceTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun coldStart_rendersFromTheTableWithoutQueryingTheProvider() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher)
        fixture.seedVisible(id = 1L, name = "cached.mkv", durationMs = 60_000L)
        fixture.markSyncedAt(System.currentTimeMillis())

        val repo = fixture.repository()
        advanceUntilIdle()

        assertEquals(listOf("cached.mkv"), repo.observeVideos().value?.map { it.displayName })
        // Nothing asked the provider: the list came straight out of the table.
        assertEquals(0, fixture.queryCount)
    }

    @Test
    fun sync_softDeletesRowsTheScanNoLongerFinds() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher)
        fixture.seedVisible(id = 1L, name = "video-1.mkv", durationMs = 30_000L)
        fixture.seedVisible(id = 2L, name = "video-2.mkv", durationMs = 30_000L)
        fixture.markSyncedAt(0L)
        fixture.providerReturns(listOf(1L))

        val repo = fixture.repository()
        repo.requestRefresh()
        fixture.settle()

        assertEquals(listOf("video-1.mkv"), repo.observeVideos().value?.map { it.displayName })
        val vanished = fixture.items.allRows.single { it.displayName == "video-2.mkv" }
        assertFalse(vanished.isVisible)
    }

    @Test
    fun sync_writesOnlyRowsWhoseMetadataChanged() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher)
        fixture.seedVisible(id = 1L, name = "video-1.mkv", durationMs = 30_000L)
        fixture.seedVisible(id = 2L, name = "video-2.mkv", durationMs = 30_000L)
        fixture.markSyncedAt(0L)
        fixture.providerReturns(
            rows = listOf(1L, 2L),
            nameOverrides = mapOf(2L to "renamed-v2.mkv"),
        )

        val repo = fixture.repository()
        repo.requestRefresh()
        fixture.settle()

        // One row changed, so one row is written — not the whole library.
        assertEquals(1, fixture.items.upsertedRows)
        assertEquals(
            setOf("video-1.mkv", "renamed-v2.mkv"),
            fixture.items.allRows.filter { it.isVisible }.map { it.displayName }.toSet(),
        )
    }

    @Test
    fun missingPermission_doesNotWipeTheVisibleLibrary() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher, permissionGranted = false)
        fixture.seedVisible(id = 1L, name = "kept.mkv", durationMs = 10_000L)
        fixture.markSyncedAt(0L)

        val repo = fixture.repository()
        repo.requestRefresh()
        fixture.settle()

        assertTrue(repo.observeVideos().value?.isNotEmpty() == true)
        assertEquals(0, fixture.items.markInvisibleCalls)
    }

    @Test
    fun missingPermission_safScanIncludesVideosPreviouslyCachedInMediaStore_andHidesMediaStore() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher, permissionGranted = false)
        // A MediaStore record that was scanned before but is now unauthorized or soft-deleted must not dedup a same-named file in an SAF folder
        fixture.seedVisible(id = 1L, name = "kept.mkv", durationMs = 10_000L)
        fixture.seedInvisible(id = 2L, name = "heytap.mp4", durationMs = 20_000L, sizeBytes = 14_432_296L)
        fixture.markSyncedAt(0L)
        fixture.safReturns(
            listOf(
                VideoMediaItem(
                    id = 99L,
                    uriString = "content://com.android.externalstorage.documents/tree/saf/document/heytap.mp4",
                    displayName = "heytap.mp4",
                    durationMs = 20_000L,
                    sizeBytes = 14_432_296L,
                    width = 1920,
                    height = 1080,
                    dateModified = 200L,
                    folderName = "HeytapHealth",
                    mimeType = "video/mp4",
                )
            )
        )

        val repo = fixture.repository()
        repo.requestRefresh()
        fixture.settle()

        val safFiltered = repo.observeFiltered(
            folder = null,
            search = "",
            sort = MediaSort.DATE_MODIFIED_DESC,
        ).first()
        assertEquals(listOf("heytap.mp4"), safFiltered.map { it.displayName })
    }

    @Test
    fun observeFilteredAndCount_excludesHiddenFoldersOnlyWhenViewingAllLibrary() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher)
        fixture.markSyncedAt(System.currentTimeMillis())
        fixture.items.seed(
            listOf(
                MediaItemEntity(
                    uri = "content://media/external/video/media/1",
                    source = MediaSource.MEDIASTORE,
                    mediaId = 1L,
                    displayName = "public-new.mkv",
                    durationMs = 10_000L,
                    sizeBytes = 100L,
                    width = 1920,
                    height = 1080,
                    dateModified = 300L,
                    folderName = "Public",
                    folderKey = "ms:Public",
                    mimeType = "video/x-matroska",
                    isVisible = true,
                    metadataUpdatedAt = 0L,
                ),
                MediaItemEntity(
                    uri = "content://media/external/video/media/2",
                    source = MediaSource.MEDIASTORE,
                    mediaId = 2L,
                    displayName = "hidden-mid.mkv",
                    durationMs = 10_000L,
                    sizeBytes = 100L,
                    width = 1920,
                    height = 1080,
                    dateModified = 200L,
                    folderName = "Secret",
                    folderKey = "ms:Secret",
                    mimeType = "video/x-matroska",
                    isVisible = true,
                    metadataUpdatedAt = 0L,
                ),
                MediaItemEntity(
                    uri = "content://media/external/video/media/3",
                    source = MediaSource.MEDIASTORE,
                    mediaId = 3L,
                    displayName = "public-old.mkv",
                    durationMs = 10_000L,
                    sizeBytes = 100L,
                    width = 1920,
                    height = 1080,
                    dateModified = 100L,
                    folderName = "Public",
                    folderKey = "ms:Public",
                    mimeType = "video/x-matroska",
                    isVisible = true,
                    metadataUpdatedAt = 0L,
                ),
            )
        )

        val repo = fixture.repository()
        // Page size 2 after excluding ms:Secret must return BOTH public items rather than truncating at LIMIT 2.
        val page1 = repo.observeFiltered(
            folder = null,
            search = "",
            sort = MediaSort.DATE_MODIFIED_DESC,
            limit = 2,
            offset = 0,
            excludedFolders = setOf(FolderId("ms:Secret")),
        ).first()
        assertEquals(listOf("public-new.mkv", "public-old.mkv"), page1.map { it.displayName })

        val total = repo.observeFilteredCount(
            folder = null,
            search = "",
            excludedFolders = setOf(FolderId("ms:Secret")),
        ).first()
        assertEquals(2, total)

        // Explicitly opening a hidden folder still shows its contents.
        val insideHidden = repo.getFiltered(
            folder = FolderId("ms:Secret"),
            search = "",
            sort = MediaSort.DATE_MODIFIED_DESC,
            excludedFolders = setOf(FolderId("ms:Secret")),
        )
        assertEquals(listOf("hidden-mid.mkv"), insideHidden.map { it.displayName })
    }

    @Test
    fun grantingPermissionThroughResolveRequest_updatesSsotAndTriggersMediaStoreSync() = runTest(dispatcher) {
        val fixture = Fixture(scope = this, dispatcher = dispatcher, permissionGranted = false)
        fixture.providerReturns(listOf(10L))
        val repo = fixture.repository()
        assertFalse(repo.mediaPermission.value.snapshot.granted)

        val attempt = repo.beginMediaPermissionRequest(shouldShowRationale = false, nowElapsedMs = 1_000L)
        fixture.setPermissionGranted(true)
        val outcome = repo.resolveMediaPermissionRequest(
            attempt = attempt,
            rationaleAfter = false,
            nowElapsedMs = 1_500L,
        )
        fixture.settle()

        assertTrue(outcome.state.snapshot.granted)
        assertTrue(repo.mediaPermission.value.snapshot.granted)
        assertFalse(repo.mediaPermission.value.isPermanentlyDenied)
        assertEquals(1, fixture.queryCount)
        assertEquals(listOf("video-10.mkv"), repo.observeVideos().value?.map { it.displayName })
    }

    @Test
    fun ensureLoaded_usesInjectedClockForFallbackStalenessWindowWhenGenerationUnavailable() = runTest(dispatcher) {
        val clock = FakeGyroClock(initialEpochMs = 10_000_000L)
        val fixture = Fixture(scope = this, dispatcher = dispatcher, clock = clock)
        fixture.markSyncedAt(10_000_000L)
        fixture.providerReturns(listOf(42L))
        val repo = fixture.repository(generationValue = null)

        // Within 30-minute fallback window: ensureLoaded skips querying MediaStore.
        clock.advanceBy(29 * 60 * 1_000L)
        repo.ensureLoaded()
        fixture.settle()
        assertEquals(0, fixture.queryCount)

        // Past 30-minute fallback window: FakeGyroClock triggers rescan without sleeping.
        clock.advanceBy(2 * 60 * 1_000L)
        repo.ensureLoaded()
        fixture.settle()
        assertEquals(1, fixture.queryCount)
    }

    private class Fixture(
        private val scope: TestScope,
        private val dispatcher: CoroutineDispatcher,
        private var permissionGranted: Boolean = true,
        private val clock: FakeGyroClock = FakeGyroClock(),
    ) {
        var queryCount = 0
            private set

        val items = FakeMediaItemDao()
        private val syncState = FakeMediaSyncStateDao()
        private val grantedFolders = MutableStateFlow<Set<Uri>>(emptySet())
        private val collectionUri = TestUri("content://media/external/video/media")

        private var providerIds: List<Long> = emptyList()
        private var nameOverrides: Map<Long, String> = emptyMap()
        private var safItems: List<VideoMediaItem> = emptyList()

        fun seedVisible(id: Long, name: String, durationMs: Long, sizeBytes: Long = 1_000L) {
            items.seed(
                listOf(
                    MediaItemEntity(
                        uri = "content://media/external/video/media/$id",
                        source = MediaSource.MEDIASTORE,
                        mediaId = id,
                        displayName = name,
                        durationMs = durationMs,
                        sizeBytes = sizeBytes,
                        width = 1920,
                        height = 1080,
                        dateModified = id,
                        folderName = "Movies",
                        folderKey = "ms:Movies",
                        mimeType = "video/x-matroska",
                        isVisible = true,
                        metadataUpdatedAt = 0L,
                    )
                )
            )
        }

        fun seedInvisible(id: Long, name: String, durationMs: Long, sizeBytes: Long = 1_000L) {
            items.seed(
                listOf(
                    MediaItemEntity(
                        uri = "content://media/external/video/media/$id",
                        source = MediaSource.MEDIASTORE,
                        mediaId = id,
                        displayName = name,
                        durationMs = durationMs,
                        sizeBytes = sizeBytes,
                        width = 1920,
                        height = 1080,
                        dateModified = id,
                        folderName = "HeytapHealth",
                        folderKey = "ms:HeytapHealth",
                        mimeType = "video/mp4",
                        isVisible = false,
                        metadataUpdatedAt = 0L,
                    )
                )
            )
        }

        fun safReturns(items: List<VideoMediaItem>) {
            safItems = items
        }

        fun markSyncedAt(timestamp: Long) {
            syncState.seed(MediaSource.MEDIASTORE, timestamp)
            syncState.seed(MediaSource.SAF, timestamp)
        }

        fun setPermissionGranted(granted: Boolean) {
            permissionGranted = granted
        }

        fun providerReturns(rows: List<Long>, nameOverrides: Map<Long, String> = emptyMap()) {
            providerIds = rows
            this.nameOverrides = nameOverrides
        }

        fun repository(generationValue: Long? = 1L): DefaultMediaRepository {
            mockkStatic(MediaStore::class)
            mockkStatic(MediaStore.Video.Media::class)
            every { MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) } returns collectionUri
            every { MediaStore.getGeneration(any(), any()) } answers {
                generationValue ?: throw UnsupportedOperationException("no generation")
            }
            // android.jar stubs return null from static helpers in JVM tests.
            mockkStatic(ContentUris::class)
            every { ContentUris.withAppendedId(any(), any()) } answers {
                TestUri("content://media/external/video/media/${secondArg<Long>()}")
            }

            val resolver = mockk<ContentResolver>(relaxed = true) {
                every { query(collectionUri, any(), any(), any(), any()) } answers {
                    queryCount++
                    cursorFor(providerIds, nameOverrides)
                }
            }
            val context = mockk<Context>(relaxed = true) {
                every { contentResolver } returns resolver
                every { checkSelfPermission(any()) } answers {
                    if (permissionGranted) android.content.pm.PackageManager.PERMISSION_GRANTED else -1
                }
            }
            val customFolderRepo = mockk<CustomFolderRepository> {
                every { savedFolderUris } returns grantedFolders
                coEvery { scanCustomFolders() } answers { safItems }
            }
            return DefaultMediaRepository(
                context = context,
                ioDispatcher = dispatcher,
                scope = scope.backgroundScope,
                customFolderRepository = customFolderRepo,
                mediaItemDao = items,
                syncStateDao = syncState,
                clock = clock,
            )
        }

        private fun cursorFor(ids: List<Long>, names: Map<Long, String>): Cursor {
            val columns = listOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.ORIENTATION,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.RELATIVE_PATH,
                MediaStore.Video.Media.BUCKET_ID,
                MediaStore.Video.Media.MIME_TYPE,
            )
            val cursor = mockk<Cursor>(relaxed = true)
            var index = -1
            every { cursor.moveToNext() } answers { index++; index < ids.size }
            columns.forEachIndexed { columnIndex, name ->
                every { cursor.getColumnIndexOrThrow(name) } returns columnIndex
                every { cursor.getColumnIndex(name) } returns columnIndex
            }
            every { cursor.getLong(any()) } answers {
                val column = firstArg<Int>()
                val id = ids[index]
                when (columns[column]) {
                    MediaStore.Video.Media._ID -> id
                    MediaStore.Video.Media.DURATION -> 30_000L
                    MediaStore.Video.Media.SIZE -> 1_000L
                    MediaStore.Video.Media.DATE_MODIFIED -> id
                    MediaStore.Video.Media.BUCKET_ID -> 7L
                    else -> 0L
                }
            }
            every { cursor.getInt(any()) } answers {
                val column = firstArg<Int>()
                when (columns[column]) {
                    MediaStore.Video.Media.WIDTH -> 1920
                    MediaStore.Video.Media.HEIGHT -> 1080
                    else -> 0
                }
            }
            every { cursor.getString(any()) } answers {
                val column = firstArg<Int>()
                val id = ids[index]
                when (columns[column]) {
                    MediaStore.Video.Media.DISPLAY_NAME -> names[id] ?: "video-$id.mkv"
                    MediaStore.Video.Media.BUCKET_DISPLAY_NAME -> "Movies"
                    MediaStore.Video.Media.RELATIVE_PATH -> "Movies/"
                    MediaStore.Video.Media.MIME_TYPE -> "video/x-matroska"
                    else -> null
                }
            }
            return cursor
        }

        /** Runs the debounce delay and the sync it schedules. */
        suspend fun settle() {
            with(scope) { advanceTimeBy(500) }
            with(scope) { advanceUntilIdle() }
        }
    }
}
