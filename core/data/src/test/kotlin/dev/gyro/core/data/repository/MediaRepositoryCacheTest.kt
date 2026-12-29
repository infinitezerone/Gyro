package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.TestUri
import android.net.Uri
import android.provider.MediaStore
import dev.gyro.core.database.entity.MediaSource
import dev.gyro.core.database.entity.MediaSyncStateEntity
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The library cache lives in the repository, not in a screen's subscription. These tests pin the
 * three invariants that make "revisiting the home screen" a zero-query operation: the first load
 * scans once, repeated refresh triggers collapse behind the debounce, and a changed MediaStore
 * generation is the only thing that causes a second automatic scan.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaRepositoryCacheTest {

    private val dispatcher = StandardTestDispatcher()

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun ensureLoaded_scansOnce_andSubsequentCallsDoNotRescan() = runTest(dispatcher) {
        val fixture = Fixture(generation = 10L, scope = this, dispatcher = dispatcher)
        val repo = fixture.repository()

        assertNull(repo.observeVideos().value)
        repo.ensureLoaded()
        fixture.settle()
        assertEquals(1, fixture.scanCount)

        repo.ensureLoaded()
        fixture.settle()
        // Same generation, cache already present: nothing to do.
        assertEquals(1, fixture.scanCount)
    }

    @Test
    fun requestRefresh_collapsesABurstIntoOneScan() = runTest(dispatcher) {
        val fixture = Fixture(generation = 10L, scope = this, dispatcher = dispatcher)
        val repo = fixture.repository()

        repeat(20) { repo.requestRefresh() }
        fixture.settle()
        assertEquals(1, fixture.scanCount)
    }

    @Test
    fun grantedFolderChange_rescansWithoutAnyScreenSubscribed() = runTest(dispatcher) {
        val fixture = Fixture(generation = 10L, scope = this, dispatcher = dispatcher)
        val repo = fixture.repository()

        repo.ensureLoaded()
        fixture.settle()
        assertEquals(1, fixture.scanCount)
        assertEquals(0, fixture.safScanCount)

        // A folder was granted while no home screen was collecting. The repository's own
        // subscription must invalidate only SAF without re-querying MediaStore.
        fixture.grantedFolders.value = setOf(TestUri("content://tree/new"))
        fixture.settle()
        assertEquals(1, fixture.scanCount)
        assertEquals(1, fixture.safScanCount)
    }

    @Test
    fun ensureLoaded_doesNotAutoRescanAlreadySyncedSaf() = runTest(dispatcher) {
        val now = System.currentTimeMillis()
        val fixture = Fixture(generation = 10L, scope = this, dispatcher = dispatcher)
        fixture.grantedFolders.value = setOf(TestUri("content://tree/anime"))
        fixture.seedSyncState(MediaSource.MEDIASTORE, lastSyncedAt = now, lastGeneration = 10L)
        fixture.seedSyncState(MediaSource.SAF, lastSyncedAt = now - 31 * 60 * 1000L, lastGeneration = 0L)

        val repo = fixture.repository()
        repo.ensureLoaded()
        fixture.settle()

        assertEquals(0, fixture.scanCount)
        assertEquals(0, fixture.safScanCount)
    }

    @Test
    fun readTimeDedup_hidesSafDuplicateWhenPermittedAndRevealsWhenRevoked() = runTest(dispatcher) {
        val dao = FakeMediaItemDao()
        dao.seed(
            listOf(
                dev.gyro.core.database.entity.MediaItemEntity(
                    uri = "content://media/external/video/media/1",
                    source = MediaSource.MEDIASTORE,
                    mediaId = 1L,
                    displayName = "4k.mp4",
                    durationMs = 10_000L,
                    sizeBytes = 1024L,
                    width = 1920,
                    height = 1080,
                    dateModified = 100L,
                    folderName = "HeavyTest",
                    folderKey = "ms:Movies/HeavyTest",
                    mimeType = "video/mp4",
                    isVisible = true,
                    metadataUpdatedAt = 100L,
                ),
                dev.gyro.core.database.entity.MediaItemEntity(
                    uri = "content://com.android.externalstorage.documents/tree/primary%3AMovies%2FHeavyTest/document/4k.mp4",
                    source = MediaSource.SAF,
                    mediaId = 2L,
                    displayName = "4k.mp4",
                    durationMs = 0L,
                    sizeBytes = 1024L,
                    width = 0,
                    height = 0,
                    dateModified = 100L,
                    folderName = "HeavyTest",
                    folderKey = "saf:HeavyTest",
                    mimeType = "video/mp4",
                    isVisible = true,
                    metadataUpdatedAt = 100L,
                ),
            )
        )

        val withMediaStore = dao.observeFolderAggregates(includeMediaStore = true).first()
        assertEquals(1, withMediaStore.size)
        assertEquals("ms:Movies/HeavyTest", withMediaStore.first().folderId)

        val withoutMediaStore = dao.observeFolderAggregates(includeMediaStore = false).first()
        assertEquals(1, withoutMediaStore.size)
        assertEquals("saf:HeavyTest", withoutMediaStore.first().folderId)
    }

    @Test
    fun ensureLoaded_rescansOnlyWhenGenerationChanged() = runTest(dispatcher) {
        val fixture = Fixture(generation = 10L, scope = this, dispatcher = dispatcher)
        val repo = fixture.repository()

        repo.ensureLoaded()
        fixture.settle()
        assertEquals(1, fixture.scanCount)

        repo.ensureLoaded()
        fixture.settle()
        assertEquals(1, fixture.scanCount)

        // An observer callback was missed; the generation check is the safety net.
        fixture.generation = 11L
        repo.ensureLoaded()
        fixture.settle()
        assertEquals(2, fixture.scanCount)
    }

    @Test
    fun observeIsSyncing_returnsFalseAfterSyncCompletes() = runTest(dispatcher) {
        val fixture = Fixture(generation = 10L, scope = this, dispatcher = dispatcher)
        val repo = fixture.repository()

        assertEquals(false, repo.observeIsSyncing().value)
        repo.requestRefresh()
        fixture.settle()
        assertEquals(false, repo.observeIsSyncing().value)
        assertEquals(1, fixture.scanCount)
    }

    private class Fixture(
        var generation: Long,
        private val scope: TestScope,
        private val dispatcher: CoroutineDispatcher,
        private val permissionGranted: Boolean = true,
    ) {
        var scanCount = 0
            private set
        var safScanCount = 0
            private set

        val grantedFolders = MutableStateFlow<Set<Uri>>(emptySet())
        private val collectionUri = TestUri("content://media/external/video/media")
        private val syncStateDao = FakeMediaSyncStateDao()

        suspend fun seedSyncState(source: String, lastSyncedAt: Long, lastGeneration: Long) {
            syncStateDao.upsert(
                MediaSyncStateEntity(
                    source = source,
                    lastSyncedAt = lastSyncedAt,
                    lastGeneration = lastGeneration,
                )
            )
        }

        fun repository(): DefaultMediaRepository {
            mockkStatic(MediaStore::class)
            mockkStatic(MediaStore.Video.Media::class)
            every { MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) } returns collectionUri
            every { MediaStore.getGeneration(any(), any()) } answers { generation }

            val cursor = mockk<Cursor>(relaxed = true) {
                every { moveToNext() } returns false
            }
            val resolver = mockk<ContentResolver>(relaxed = true) {
                every {
                    query(collectionUri, any(), any(), any(), any())
                } answers {
                    scanCount++
                    cursor
                }
            }
            val context = mockk<Context>(relaxed = true) {
                every { contentResolver } returns resolver
                if (!permissionGranted) {
                    every { checkSelfPermission(any()) } returns android.content.pm.PackageManager.PERMISSION_DENIED
                }
            }
            val customFolderRepo = mockk<CustomFolderRepository> {
                every { savedFolderUris } returns grantedFolders
                coEvery { scanCustomFolders() } answers {
                    safScanCount++
                    emptyList()
                }
            }
            return DefaultMediaRepository(
                context = context,
                ioDispatcher = dispatcher,
                scope = scope.backgroundScope,
                customFolderRepository = customFolderRepo,
                mediaItemDao = FakeMediaItemDao(),
                syncStateDao = syncStateDao,
            )
        }

        /** Run the debounce delay and the scan it schedules. */
        suspend fun settle() {
            with(scope) { advanceTimeBy(500) }
        }
    }
}
