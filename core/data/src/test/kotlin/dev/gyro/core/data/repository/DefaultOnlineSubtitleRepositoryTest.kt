package dev.gyro.core.data.repository

import android.content.Context
import android.net.TestUri
import android.net.Uri
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.UserSettings
import dev.gyro.core.network.subtitle.OnlineSubtitleProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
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

    private fun fakeSettingsRepository(
        sources: Map<String, OnlineSubtitleSourceConfig> = mapOf(
            OnlineSubtitleSourceId.OPENSUBTITLES.key to OnlineSubtitleSourceConfig(enabled = true, apiKey = "k1"),
            OnlineSubtitleSourceId.ASSRT.key to OnlineSubtitleSourceConfig(enabled = true, apiKey = "k2"),
        ),
    ): SettingsRepository = mockk(relaxed = true) {
        every { settings } returns flowOf(UserSettings(onlineSubtitleSources = sources))
    }

    @Test
    fun search_returnsNoEnabledSourcesWhenNoneConfigured() = runBlocking {
        val provider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.OPENSUBTITLES
            override suspend fun search(query: String, apiKey: String) = emptyList<OnlineSubtitleItem>()
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = false
        }
        val repo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(provider),
            settingsRepository = fakeSettingsRepository(emptyMap()),
        )

        val result = repo.search("Movie")
        assertTrue(result is OnlineSubtitleSearchResult.NoEnabledSources)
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
            sourceName = OnlineSubtitleSourceId.OPENSUBTITLES.displayName,
        )
        val goodProvider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.OPENSUBTITLES
            override suspend fun search(query: String, apiKey: String) = listOf(sample, sample)
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = true
        }
        val failingProvider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.ASSRT
            override suspend fun search(query: String, apiKey: String): List<OnlineSubtitleItem> {
                throw IOException("timeout")
            }
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = false
        }

        val repo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(failingProvider, goodProvider),
            settingsRepository = fakeSettingsRepository(),
        )

        val result = repo.search("Movie")
        assertTrue(result is OnlineSubtitleSearchResult.Success)
        val success = result as OnlineSubtitleSearchResult.Success
        assertEquals(listOf(sample), success.items)
        assertEquals(2, success.sourceStatuses.size)
        assertTrue(success.sourceStatuses.any { it.errorMessage == "timeout" })

        val allBrokenRepo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(failingProvider),
            settingsRepository = fakeSettingsRepository(),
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
            sourceName = OnlineSubtitleSourceId.OPENSUBTITLES.displayName,
        )
        val provider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.OPENSUBTITLES
            override suspend fun search(query: String, apiKey: String) = emptyList<OnlineSubtitleItem>()
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String): Boolean {
                targetFile.writeText("1\n00:00:00,000 --> 00:00:01,000\nHi\n")
                return true
            }
        }
        val failingProvider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.OPENSUBTITLES
            override suspend fun search(query: String, apiKey: String) = emptyList<OnlineSubtitleItem>()
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = false
        }

        val repo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(provider),
            settingsRepository = fakeSettingsRepository(),
        )
        val uri = repo.downloadToCache(item)
        assertNotNull(uri)
        val cachedFiles = File(cacheDir, "online_subtitles").listFiles()
        assertEquals(1, cachedFiles?.size)

        val failingRepo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(failingProvider),
            settingsRepository = fakeSettingsRepository(),
        )
        assertNull(failingRepo.downloadToCache(item))
    }

    @Test
    fun search_ranksMatchingReleaseGroupAndEpisodeFirst() = runBlocking {
        val wrongEp = OnlineSubtitleItem(
            id = "1",
            title = "Frieren E04",
            fileName = "Frieren.E04.chs.ass",
            extension = "ass",
            languages = listOf("zh"),
            downloadUrl = "https://example.com/e04.ass",
            sourceName = OnlineSubtitleSourceId.OPENSUBTITLES.displayName,
            score = 10.0,
        )
        val genericMatch = OnlineSubtitleItem(
            id = "2",
            title = "Frieren E05",
            fileName = "Frieren.E05.srt",
            extension = "srt",
            languages = listOf("zh"),
            downloadUrl = "https://example.com/e05.srt",
            sourceName = OnlineSubtitleSourceId.OPENSUBTITLES.displayName,
            score = 10.0,
        )
        val groupMatch = OnlineSubtitleItem(
            id = "3",
            title = "[VCB-Studio] Frieren - 05 [1080p]",
            fileName = "VCB-Studio.Frieren.05.chs.ass",
            extension = "ass",
            languages = listOf("zh"),
            downloadUrl = "https://example.com/vcb.ass",
            sourceName = OnlineSubtitleSourceId.OPENSUBTITLES.displayName,
            score = 5.0,
        )
        val provider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.OPENSUBTITLES
            override suspend fun search(query: String, apiKey: String) = listOf(wrongEp, genericMatch, groupMatch)
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = true
        }

        val repo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(provider),
            settingsRepository = fakeSettingsRepository(),
        )
        val result = repo.search(
            query = "Frieren E05",
            mediaTitle = "[VCB-Studio] Frieren - 05 [Ma10p_1080p][x265].mkv",
        ) as OnlineSubtitleSearchResult.Success

        assertEquals(listOf("3", "2", "1"), result.items.map { it.id })
    }

    @Test
    fun search_ranksHashMatchAbovePlainKeywordMatches() = runBlocking {
        val keywordItem = OnlineSubtitleItem(
            id = "kw",
            title = "Movie",
            fileName = "Movie.chs.ass",
            extension = "ass",
            languages = listOf("zh"),
            downloadUrl = "https://example.com/kw.ass",
            sourceName = OnlineSubtitleSourceId.OPENSUBTITLES.displayName,
            score = 10.0,
            isHashMatch = false,
        )
        val hashItem = OnlineSubtitleItem(
            id = "hash",
            title = "Movie Hash",
            fileName = "Movie.srt",
            extension = "srt",
            languages = listOf("zh"),
            downloadUrl = "https://example.com/hash.srt",
            sourceName = OnlineSubtitleSourceId.THUNDER.displayName,
            score = 1.0,
            isHashMatch = true,
        )
        val thunderProvider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.THUNDER
            override val requiresApiKey = false
            override suspend fun search(query: String, apiKey: String) = listOf(hashItem)
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = true
        }
        val osProvider = object : OnlineSubtitleProvider {
            override val id = OnlineSubtitleSourceId.OPENSUBTITLES
            override suspend fun search(query: String, apiKey: String) = listOf(keywordItem)
            override suspend fun download(item: OnlineSubtitleItem, targetFile: File, apiKey: String) = true
        }

        val repo = DefaultOnlineSubtitleRepository(
            context = context,
            ioDispatcher = Dispatchers.IO,
            providers = setOf(osProvider, thunderProvider),
            settingsRepository = fakeSettingsRepository(),
        )
        val result = repo.search("Movie") as OnlineSubtitleSearchResult.Success
        assertEquals(listOf("hash", "kw"), result.items.map { it.id })
    }
}
