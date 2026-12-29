package dev.gyro.core.data.repository

import android.net.TestUri
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultExternalSubtitleStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun importFromUri_persistsDeduplicatesAndMeasures() = runTest(testDispatcher) {
        val storeDir = tempFolder.newFolder("external_subtitles")
        val sourceFile = File(tempFolder.root, "episode1.eng.ass").apply {
            writeText("[Script Info]\nTitle: English\n")
        }
        val store = DefaultExternalSubtitleStore(storeDir, testDispatcher)

        val first = store.importFromUri(TestUri("file://${sourceFile.absolutePath}"))
        val second = store.importFromUri(TestUri("file://${sourceFile.absolutePath}"))
        assertNotNull(first)
        assertEquals(first?.fileName, second?.fileName)
        assertEquals("episode1.eng.ass", first?.title)
        assertTrue(first!!.fileName.endsWith(".ass"))

        val resolved = store.resolveFile(first)
        assertNotNull(resolved)
        assertEquals(sourceFile.readText(), resolved!!.readText())

        val (bytes, count) = store.measureUsage()
        assertEquals(1, count)
        assertEquals(sourceFile.length(), bytes)
    }

    @Test
    fun importFromUri_rejectsOversizedFiles() = runTest(testDispatcher) {
        val storeDir = tempFolder.newFolder("external_subtitles")
        val oversized = File(tempFolder.root, "huge.sup")
        RandomAccessFile(oversized, "rw").use { raf ->
            raf.setLength(DefaultExternalSubtitleStore.MAX_EXTERNAL_SUBTITLE_BYTES + 1L)
        }
        val store = DefaultExternalSubtitleStore(storeDir, testDispatcher)

        assertNull(store.importFromUri(TestUri("file://${oversized.absolutePath}")))
        assertEquals(0L to 0, store.measureUsage())
    }

    @Test
    fun importFromUri_rejectsNonSubtitleExtensions() = runTest(testDispatcher) {
        val storeDir = tempFolder.newFolder("external_subtitles")
        val pdf = File(tempFolder.root, "document.pdf").apply { writeText("%PDF-1.4\n") }
        val store = DefaultExternalSubtitleStore(storeDir, testDispatcher)

        assertNull(store.importFromUri(TestUri("file://${pdf.absolutePath}")))
        assertEquals(0L to 0, store.measureUsage())
    }

    @Test
    fun pruneUnreferenced_andClearAll_removeFiles() = runTest(testDispatcher) {
        val storeDir = tempFolder.newFolder("external_subtitles")
        val sub1 = File(tempFolder.root, "sub1.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n") }
        val sub2 = File(tempFolder.root, "sub2.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n") }
        val store = DefaultExternalSubtitleStore(storeDir, testDispatcher)

        val p1 = store.importFromUri(TestUri("file://${sub1.absolutePath}"))!!
        val p2 = store.importFromUri(TestUri("file://${sub2.absolutePath}"))!!
        assertEquals(2, store.measureUsage().second)

        val freed = store.pruneUnreferenced(setOf(p1.fileName))
        assertEquals(sub2.length(), freed)
        assertNotNull(store.resolveFile(p1))
        assertNull(store.resolveFile(p2))

        val clearedBytes = store.clearAll()
        assertEquals(sub1.length(), clearedBytes)
        assertEquals(0L to 0, store.measureUsage())
    }
}
