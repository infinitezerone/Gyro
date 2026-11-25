package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.TestUri
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultCustomFolderRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun scanCustomFolders_deduplicatesByUriStringAcrossTrees() = runTest(testDispatcher) {
        val treeA = TestUri("content://com.android.externalstorage.documents/tree/primary%3AMovies")
        val treeB = TestUri("content://com.android.externalstorage.documents/tree/primary%3AVideos")
        val sharedDocUri = TestUri("content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3Ashared.mkv")
        val uniqueDocUri = TestUri("content://com.android.externalstorage.documents/tree/primary%3AVideos/document/primary%3Aunique.mkv")

        mockkStatic(Uri::class)
        mockkStatic(DocumentsContract::class)
        every { Uri.parse(any()) } answers { TestUri(firstArg()) }
        every { DocumentsContract.getTreeDocumentId(treeA) } returns "primary:Movies"
        every { DocumentsContract.getTreeDocumentId(treeB) } returns "primary:Videos"
        every { DocumentsContract.buildDocumentUriUsingTree(treeA, "primary:Movies") } returns TestUri("content://doc/rootA")
        every { DocumentsContract.buildDocumentUriUsingTree(treeB, "primary:Videos") } returns TestUri("content://doc/rootB")
        every { DocumentsContract.buildChildDocumentsUriUsingTree(treeA, "primary:Movies") } returns TestUri("content://children/A")
        every { DocumentsContract.buildChildDocumentsUriUsingTree(treeB, "primary:Videos") } returns TestUri("content://children/B")
        every { DocumentsContract.buildDocumentUriUsingTree(treeA, "doc_shared") } returns sharedDocUri
        every { DocumentsContract.buildDocumentUriUsingTree(treeB, "doc_shared") } returns sharedDocUri
        every { DocumentsContract.buildDocumentUriUsingTree(treeB, "doc_unique") } returns uniqueDocUri

        val resolver = mockk<ContentResolver>(relaxed = true)
        every { resolver.query(TestUri("content://doc/rootA"), any(), null, null, null) } returns null
        every { resolver.query(TestUri("content://doc/rootB"), any(), null, null, null) } returns null
        every { resolver.query(TestUri("content://children/A"), any(), null, null, null) } returns fakeDocCursor(
            listOf(arrayOf("doc_shared", "shared.mkv", "video/x-matroska", 1024L, 1_000_000L))
        )
        every { resolver.query(TestUri("content://children/B"), any(), null, null, null) } returns fakeDocCursor(
            listOf(
                arrayOf("doc_shared", "shared.mkv", "video/x-matroska", 1024L, 1_000_000L),
                arrayOf("doc_unique", "unique.mkv", "video/x-matroska", 2048L, 2_000_000L),
            )
        )

        val context = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver
        }
        val fakeStore = object : DataStore<List<String>> {
            private val state = MutableStateFlow(listOf(treeA.toString(), treeB.toString()))
            override val data: Flow<List<String>> = state
            override suspend fun updateData(transform: suspend (t: List<String>) -> List<String>): List<String> {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }
        val repository = DefaultCustomFolderRepository(context, fakeStore, testDispatcher)

        val items = repository.scanCustomFolders()

        assertEquals(2, items.size)
        assertEquals(listOf(sharedDocUri.toString(), uniqueDocUri.toString()), items.map { it.uriString })
    }

    @Test
    fun scanCustomFolders_scansHiddenSubdirsAndSkipsSystemJunk() = runTest(testDispatcher) {
        val treeUri = TestUri("content://com.android.externalstorage.documents/tree/primary%3AVault")
        val rootChildrenUri = TestUri("content://children/root")
        val hiddenChildrenUri = TestUri("content://children/hidden")
        val thumbsChildrenUri = TestUri("content://children/thumbs")
        val validHiddenVideoUri = TestUri("content://doc/secret_ep01.mkv")

        mockkStatic(Uri::class)
        mockkStatic(DocumentsContract::class)
        every { Uri.parse(treeUri.toString()) } returns treeUri
        every { DocumentsContract.getTreeDocumentId(treeUri) } returns "primary:Vault"
        every { DocumentsContract.buildDocumentUriUsingTree(treeUri, "primary:Vault") } returns TestUri("content://doc/root")
        every { DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, "primary:Vault") } returns rootChildrenUri
        every { DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, "doc_hidden_dir") } returns hiddenChildrenUri
        every { DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, "doc_thumbs_dir") } returns thumbsChildrenUri
        every { DocumentsContract.buildDocumentUriUsingTree(treeUri, "doc_secret_video") } returns validHiddenVideoUri

        val resolver = mockk<ContentResolver>(relaxed = true)
        every { resolver.query(TestUri("content://doc/root"), any(), null, null, null) } returns null
        every { resolver.query(rootChildrenUri, any(), null, null, null) } returns fakeDocCursor(
            listOf(
                arrayOf("doc_hidden_dir", ".hidden_anime", DocumentsContract.Document.MIME_TYPE_DIR, 0L, 1_000_000L),
                arrayOf("doc_thumbs_dir", ".thumbnails", DocumentsContract.Document.MIME_TYPE_DIR, 0L, 1_000_000L),
                arrayOf("doc_nomedia", ".nomedia", "application/octet-stream", 0L, 1_000_000L),
                arrayOf("doc_trashed", ".trashed-1700-clip.mp4", "video/mp4", 1024L, 1_000_000L),
                arrayOf("doc_apple", "._ep01.mkv", "video/x-matroska", 512L, 1_000_000L),
            )
        )
        every { resolver.query(hiddenChildrenUri, any(), null, null, null) } returns fakeDocCursor(
            listOf(arrayOf("doc_secret_video", "secret_ep01.mkv", "video/x-matroska", 2048L, 2_000_000L))
        )
        every { resolver.query(thumbsChildrenUri, any(), null, null, null) } returns fakeDocCursor(
            listOf(arrayOf("doc_thumb_video", "thumb.mp4", "video/mp4", 128L, 2_000_000L))
        )

        val context = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver
        }
        val fakeStore = object : DataStore<List<String>> {
            private val state = MutableStateFlow(listOf(treeUri.toString()))
            override val data: Flow<List<String>> = state
            override suspend fun updateData(transform: suspend (t: List<String>) -> List<String>): List<String> = state.value
        }
        val repository = DefaultCustomFolderRepository(context, fakeStore, testDispatcher)

        val items = repository.scanCustomFolders()

        assertEquals(listOf(validHiddenVideoUri.toString()), items.map { it.uriString })
    }

    private fun fakeDocCursor(rows: List<Array<Any?>>): Cursor {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        var rowIndex = -1
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.getColumnIndexOrThrow(any()) } answers { columns.indexOf(firstArg()) }
        every { cursor.moveToNext() } answers {
            rowIndex++
            rowIndex in rows.indices
        }
        every { cursor.getString(any()) } answers { rows[rowIndex][firstArg<Int>()] as? String }
        every { cursor.getLong(any()) } answers { (rows[rowIndex][firstArg<Int>()] as? Number)?.toLong() ?: 0L }
        return cursor
    }
}
