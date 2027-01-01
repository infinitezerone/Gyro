package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.TestUri
import android.provider.MediaStore
import dev.gyro.core.model.VideoMediaItem
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultMediaRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun getVideos_filtersPendingAndDeduplicatesByUriAndNameSize() = runTest(testDispatcher) {
        val collectionUri = TestUri("content://media/external/video/media")
        mockkStatic(MediaStore.Video.Media::class)
        mockkStatic(ContentUris::class)
        every { MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) } returns collectionUri
        every {
            ContentUris.withAppendedId(any(), any())
        } answers {
            TestUri("content://media/external/video/media/${secondArg<Long>()}")
        }

        val mediaStoreCursor = fakeMediaCursor(
            listOf(
                arrayOf(1L, "ep01.mkv", 120_000L, 500_000L, 1920, 1080, 1000L, "Anime", "video/x-matroska"),
            )
        )
        val resolver = mockk<ContentResolver>(relaxed = true)
        every {
            resolver.query(
                collectionUri,
                any(),
                "${MediaStore.Video.Media.IS_PENDING} = 0",
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
            )
        } returns mediaStoreCursor

        val context = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver
        }

        val customFolderRepo = mockk<CustomFolderRepository>()
        every { customFolderRepo.savedFolderUris } returns kotlinx.coroutines.flow.emptyFlow()
        coEvery { customFolderRepo.scanCustomFolders() } returns listOf(
            // Same URI as MediaStore entry -> excluded
            VideoMediaItem(
                id = 10L,
                uriString = "content://media/external/video/media/1",
                displayName = "ep01_renamed.mkv",
                durationMs = 0L,
                sizeBytes = 999L,
                width = 0,
                height = 0,
                dateModified = 1000L,
                folderName = "Custom",
                mimeType = "video/x-matroska",
            ),
            // Same (displayName, sizeBytes) as MediaStore entry via SAF URI -> excluded
            VideoMediaItem(
                id = 11L,
                uriString = "content://com.android.externalstorage.documents/tree/primary%3AAnime/document/ep01.mkv",
                displayName = "ep01.mkv",
                durationMs = 0L,
                sizeBytes = 500_000L,
                width = 0,
                height = 0,
                dateModified = 1000L,
                folderName = "Anime",
                mimeType = "video/x-matroska",
            ),
            // Unique custom item -> included
            VideoMediaItem(
                id = 12L,
                uriString = "content://com.android.externalstorage.documents/tree/primary%3AAnime/document/ova.mkv",
                displayName = "ova.mkv",
                durationMs = 0L,
                sizeBytes = 300_000L,
                width = 0,
                height = 0,
                dateModified = 2000L,
                folderName = "Anime",
                mimeType = "video/x-matroska",
            ),
            // Duplicate custom item from overlapping SAF tree -> excluded
            VideoMediaItem(
                id = 13L,
                uriString = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/ova.mkv",
                displayName = "ova.mkv",
                durationMs = 0L,
                sizeBytes = 300_000L,
                width = 0,
                height = 0,
                dateModified = 2000L,
                folderName = "Movies",
                mimeType = "video/x-matroska",
            ),
        )

        val repository = DefaultMediaRepository(
            context = context,
            ioDispatcher = testDispatcher,
            scope = backgroundScope,
            customFolderRepository = customFolderRepo,
            mediaItemDao = FakeMediaItemDao(),
            syncStateDao = FakeMediaSyncStateDao(),
        )
        val videos = repository.getVideos()

        assertEquals(listOf("ep01.mkv", "ova.mkv"), videos.map { it.displayName })
        verify(exactly = 1) {
            resolver.query(
                collectionUri,
                any(),
                "${MediaStore.Video.Media.IS_PENDING} = 0",
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
            )
        }
    }

    @Test
    fun getVideos_swapsDimensionsForQuarterTurnOrientation() = runTest(testDispatcher) {
        val collectionUri = TestUri("content://media/external/video/media")
        mockkStatic(MediaStore.Video.Media::class)
        mockkStatic(ContentUris::class)
        every { MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) } returns collectionUri
        every {
            ContentUris.withAppendedId(any(), any())
        } answers {
            TestUri("content://media/external/video/media/${secondArg<Long>()}")
        }

        val mediaStoreCursor = fakeMediaCursor(
            rows = listOf(
                arrayOf(1L, "portrait_hdr.mp4", 60_000L, 100_000L, 1920, 1080, 90, 2000L, "Camera", "video/mp4"),
                arrayOf(2L, "landscape_flipped.mp4", 60_000L, 100_000L, 1920, 1080, 180, 1000L, "Camera", "video/mp4"),
            ),
            includeOrientation = true,
        )
        val resolver = mockk<ContentResolver>(relaxed = true)
        every {
            resolver.query(
                collectionUri,
                any(),
                "${MediaStore.Video.Media.IS_PENDING} = 0",
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
            )
        } returns mediaStoreCursor

        val context = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver
        }
        val customFolderRepo = mockk<CustomFolderRepository>()
        every { customFolderRepo.savedFolderUris } returns kotlinx.coroutines.flow.emptyFlow()
        coEvery { customFolderRepo.scanCustomFolders() } returns emptyList()

        val repository = DefaultMediaRepository(
            context = context,
            ioDispatcher = testDispatcher,
            scope = backgroundScope,
            customFolderRepository = customFolderRepo,
            mediaItemDao = FakeMediaItemDao(),
            syncStateDao = FakeMediaSyncStateDao(),
        )
        val videos = repository.getVideos()

        assertEquals(2, videos.size)
        // 90° / 270° rotated portrait stream -> display dimensions must swap to 1080x1920
        assertEquals(1080, videos[0].width)
        assertEquals(1920, videos[0].height)
        // 180° stays 1920x1080
        assertEquals(1920, videos[1].width)
        assertEquals(1080, videos[1].height)
    }

    private fun fakeMediaCursor(
        rows: List<Array<Any?>>,
        includeOrientation: Boolean = false,
    ): Cursor {
        val columns = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.DISPLAY_NAME)
            add(MediaStore.Video.Media.DURATION)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT)
            if (includeOrientation) {
                add(MediaStore.Video.Media.ORIENTATION)
            }
            add(MediaStore.Video.Media.DATE_MODIFIED)
            add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            add(MediaStore.Video.Media.MIME_TYPE)
            // The new columns are appended at the end so existing row arrays need no reshuffling; out-of-range reads return empty, same as a provider not returning these columns.
            add(MediaStore.Video.Media.RELATIVE_PATH)
            add(MediaStore.Video.Media.BUCKET_ID)
        }
        var rowIndex = -1
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.getColumnIndexOrThrow(any()) } answers { columns.indexOf(firstArg()) }
        every { cursor.getColumnIndex(any()) } answers { columns.indexOf(firstArg()) }
        every { cursor.moveToNext() } answers {
            rowIndex++
            rowIndex in rows.indices
        }
        every { cursor.getString(any()) } answers {
            val row = rows[rowIndex]
            val index = firstArg<Int>()
            if (index in row.indices) row[index] as? String else null
        }
        every { cursor.getLong(any()) } answers {
            val row = rows[rowIndex]
            val index = firstArg<Int>()
            if (index in row.indices) (row[index] as? Number)?.toLong() ?: 0L else 0L
        }
        every { cursor.getInt(any()) } answers {
            val row = rows[rowIndex]
            val index = firstArg<Int>()
            if (index in row.indices) (row[index] as? Number)?.toInt() ?: 0 else 0
        }
        return cursor
    }
}
