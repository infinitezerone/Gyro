package dev.gyro.core.data.repository

import android.content.Context
import android.net.TestUri
import android.net.Uri
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.network.subtitle.OnlineSubtitleProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DefaultOnlineSubtitleRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var cacheDir: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        cacheDir = tempFolder.newFolder("cache")
        context = mockk(relaxed = true)
        every { context.cacheDir } returns cacheDir
        mockkStatic(Uri::class)
        every { Uri.fromFile(any()) } answers {
            TestUri("file://${firstArg<File>().absolutePath}")
        }
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
    }

    @Test
    fun search_aggregatesProvidersAndSurvivesPartialFailure() = runBlocking {
        val sample = OnlineSubtitleItem(
            id = "1",
            title = "Movie Sub",
            fileName = "movie.srt",
            extension = "srt",
            languages = listOf("zh"),
            downloadUrl = "https://example.com/movie.srt",
            sourceName = "Good",
        )
        val goodProvider = object : OnlineSubtitleProvider {
            override val name = "Good"
            override suspend fun search(query: String) = listOf(sample, sample)
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File) = true
        }
        val failingProvider = object : OnlineSubtitleProvider {
            override val name = "Broken"
            override suspend fun search(query: String): List<OnlineSubtitleItem> {
                throw IOException("timeout")
            }
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File) = false
        }

        val repo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(failingProvider, goodProvider),
        )

        val result = repo.search("Movie")
        assertTrue(result is OnlineSubtitleSearchResult.Success)
        assertEquals(listOf(sample), (result as OnlineSubtitleSearchResult.Success).items)

        val allBrokenRepo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(failingProvider),
        )
        val errorResult = allBrokenRepo.search("Movie")
        assertTrue(errorResult is OnlineSubtitleSearchResult.Error)
        assertEquals("timeout", (errorResult as OnlineSubtitleSearchResult.Error).message)
    }

    @Test
    fun downloadToCache_writesIntoOnlineSubtitlesCacheAndReturnsFileUri() = runBlocking {
        val item = OnlineSubtitleItem(
            id = "1",
            title = "Test",
            fileName = "Interstellar.简体.srt",
            extension = "srt",
            languages = listOf("简体"),
            downloadUrl = "https://example.com/interstellar.srt",
            sourceName = "Thunder",
        )
        val provider = object : OnlineSubtitleProvider {
            override val name = "Thunder"
            override suspend fun search(query: String) = emptyList<OnlineSubtitleItem>()
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File): Boolean {
                targetFile.writeText("1\n00:00:00,000 --> 00:00:01,000\nHi\n")
                return true
            }
        }
        val failingProvider = object : OnlineSubtitleProvider {
            override val name = "Thunder"
            override suspend fun search(query: String) = emptyList<OnlineSubtitleItem>()
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File) = false
        }

        val repo = DefaultOnlineSubtitleRepository(context, Dispatchers.IO, setOf(provider))
        val uri = repo.downloadToCache(item)
        assertNotNull(uri)
        val cachedFiles = File(cacheDir, "online_subtitles").listFiles().orEmpty()
        assertEquals(1, cachedFiles.size)
        assertTrue(cachedFiles[0].name.endsWith(".srt"))
        assertTrue(cachedFiles[0].readText().contains("Hi"))

        val failRepo = DefaultOnlineSubtitleRepository(context, Dispatchers.IO, setOf(failingProvider))
        assertNull(failRepo.downloadToCache(item))
    }
}
