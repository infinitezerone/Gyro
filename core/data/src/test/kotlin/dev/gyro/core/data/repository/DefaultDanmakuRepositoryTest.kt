package dev.gyro.core.data.repository

import android.content.Context
import android.net.TestUri
import android.net.Uri
import dev.gyro.core.database.dao.DanmakuBindingDao
import dev.gyro.core.database.entity.DanmakuBindingEntity
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuMatchState
import dev.gyro.core.model.DanmakuSourceType
import dev.gyro.core.network.danmaku.DandanplayClient
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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

class DefaultDanmakuRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var context: Context
    private lateinit var repository: DefaultDanmakuRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        context = mockk(relaxed = true)
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { TestUri(firstArg()) }
        every { Uri.fromFile(any()) } answers { TestUri("file://${firstArg<File>().absolutePath}") }

        val client = DandanplayClient(OkHttpClient(), Dispatchers.IO)
        repository = DefaultDanmakuRepository(
            context = context,
            dandanplayClient = client,
            ioDispatcher = Dispatchers.IO,
            defaultDispatcher = Dispatchers.Default,
        )
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        server.shutdown()
    }

    @Test
    fun loadForMedia_prefersCompanionXmlWhenPresent() = runBlocking {
        val dir = tempFolder.newFolder("anime")
        val videoFile = File(dir, "[SubsPlease] Frieren - 04 [1080p].mkv").apply { writeText("video") }
        val xmlFile = File(dir, "[SubsPlease] Frieren - 04 [1080p].xml").apply {
            writeText("""<i><d p="1.5,1,25,16777215">Local XML comment</d></i>""")
        }

        val result = repository.loadForMedia(
            mediaUri = "file://${videoFile.absolutePath}",
            mediaTitle = videoFile.name,
        )

        assertEquals(DanmakuSourceType.LOCAL_XML, result.sourceType)
        assertEquals(1, result.items.size)
        assertEquals("Local XML comment", result.items[0].text)
        assertEquals("file://${xmlFile.absolutePath}", result.localXmlUri)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun loadForMedia_parsesFilenameAndAutoMatchesEpisode() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "hasMore": false,
                      "animes": [
                        {
                          "animeId": 1,
                          "animeTitle": "Frieren Beyond Journeys End",
                          "episodes": [
                            {"episodeId": 1004, "episodeTitle": "第04话 魂之眠地"}
                          ]
                        },
                        {
                          "animeId": 2,
                          "animeTitle": "Other Show",
                          "episodes": [
                            {"episodeId": 2004, "episodeTitle": "第04话 其他"}
                          ]
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"count":1,"comments":[{"cid":1,"p":"5.0,1,16777215","m":"Nice episode"}]}""")
        )

        val config = DanmakuConfig(endpoint = server.url("/").toString().removeSuffix("/"))
        val result = repository.loadForMedia(
            mediaUri = "content://media/external/video/99",
            mediaTitle = "[SubsPlease] Frieren Beyond Journeys End - 04 [1080p].mkv",
            config = config,
        )

        assertNull(result.errorMessage)
        assertEquals(DanmakuSourceType.DANDANPLAY, result.sourceType)
        assertEquals(1, result.items.size)
        assertEquals("Nice episode", result.items[0].text)
        assertNotNull(result.match)
        assertEquals(DanmakuMatchState.AUTO_MATCHED, result.match?.state)
        assertEquals(1004L, result.match?.chosen?.episodeId)
    }

    @Test
    fun loadForMedia_withoutEndpointUsesNoOnlineService() = runBlocking {
        val result = repository.loadForMedia(
            mediaUri = "content://media/external/video/99",
            mediaTitle = "[SubsPlease] Frieren - 04 [1080p].mkv",
            config = DanmakuConfig(),
        )

        assertEquals(DanmakuSourceType.NONE, result.sourceType)
        assertTrue(result.items.isEmpty())
        assertNull(result.errorMessage)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun searchAndLoad_withoutEndpointMakesNoRequest() = runBlocking {
        val result = repository.searchAndLoad(
            mediaUri = "content://media/external/video/99",
            query = "Frieren",
            episode = null,
            config = DanmakuConfig(),
        )

        assertTrue(result.items.isEmpty())
        assertEquals(DanmakuSourceType.NONE, result.sourceType)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun loadFromCandidate_marksUserOverride() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"count":1,"comments":[{"cid":1,"p":"2.0,5,16711680","m":"Override hit"}]}""")
        )
        val c1 = DanmakuEpisodeCandidate(1, "A", 11, "EP01")
        val c2 = DanmakuEpisodeCandidate(2, "B", 22, "EP01")
        val config = DanmakuConfig(endpoint = server.url("/").toString().removeSuffix("/"))

        val result = repository.loadFromCandidate(
            mediaUri = "content://video/1",
            candidate = c2,
            allCandidates = listOf(c1, c2),
            config = config,
        )

        assertEquals(DanmakuMatchState.USER_OVERRIDE, result.match?.state)
        assertEquals(22L, result.match?.chosen?.episodeId)
        assertTrue(result.items.isNotEmpty())
    }

    @Test
    fun loadForMedia_usesPersistedCandidateAndOffsetFromDao() = runBlocking {
        val store = LinkedHashMap<String, DanmakuBindingEntity>()
        val fakeDao = object : DanmakuBindingDao {
            override suspend fun get(mediaUri: String): DanmakuBindingEntity? = store[mediaUri]
            override suspend fun upsert(binding: DanmakuBindingEntity) {
                store[binding.mediaUri] = binding
            }
            override suspend fun delete(mediaUri: String) {
                store.remove(mediaUri)
            }
        }
        val daoRepo = DefaultDanmakuRepository(
            context = context,
            dandanplayClient = DandanplayClient(OkHttpClient(), Dispatchers.IO),
            bindingDao = fakeDao,
            ioDispatcher = Dispatchers.IO,
            defaultDispatcher = Dispatchers.Default,
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"count":1,"comments":[{"cid":1,"p":"3.0,1,16777215","m":"Bound"}]}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"count":1,"comments":[{"cid":1,"p":"3.0,1,16777215","m":"Reloaded"}]}""")
        )
        val config = DanmakuConfig(endpoint = server.url("/").toString().removeSuffix("/"))
        val mediaUri = "content://video/bound"
        val candidate = DanmakuEpisodeCandidate(7, "Bound Anime", 701, "EP01")

        daoRepo.loadFromCandidate(mediaUri, candidate, listOf(candidate), config)
        daoRepo.saveTimeOffset(mediaUri, -1500L)

        val reloaded = daoRepo.loadForMedia(mediaUri, "Ignored Filename", config)
        assertEquals(DanmakuMatchState.USER_OVERRIDE, reloaded.match?.state)
        assertEquals(701L, reloaded.match?.chosen?.episodeId)
        assertEquals(-1500L, reloaded.timeOffsetMs)
        assertEquals("Reloaded", reloaded.items.single().text)
    }

    @Test
    fun loadFromXmlUri_contentUri_persistsLocalCopyAndStoresFileUri() = runBlocking {
        val filesRoot = tempFolder.newFolder("app_files")
        val resolver = mockk<android.content.ContentResolver>(relaxed = true)
        val xmlBytes = """<?xml version="1.0" encoding="UTF-8"?><i><d p="1.5,1,25,16777215,0,0,u,1">Saved XML</d></i>""".toByteArray()
        val contentUri = TestUri("content://com.android.externalstorage.documents/document/primary%3Atest.xml")
        every { context.filesDir } returns filesRoot
        every { context.contentResolver } returns resolver
        every { resolver.openInputStream(contentUri) } answers { xmlBytes.inputStream() }
        every { Uri.fromFile(any()) } answers { TestUri("file://${firstArg<File>().absolutePath}") }

        val store = LinkedHashMap<String, DanmakuBindingEntity>()
        val fakeDao = object : DanmakuBindingDao {
            override suspend fun get(mediaUri: String): DanmakuBindingEntity? = store[mediaUri]
            override suspend fun upsert(binding: DanmakuBindingEntity) {
                store[binding.mediaUri] = binding
            }
            override suspend fun delete(mediaUri: String) {
                store.remove(mediaUri)
            }
        }
        val daoRepo = DefaultDanmakuRepository(
            context = context,
            dandanplayClient = DandanplayClient(OkHttpClient(), Dispatchers.IO),
            bindingDao = fakeDao,
            ioDispatcher = Dispatchers.IO,
            defaultDispatcher = Dispatchers.Default,
        )

        val result = daoRepo.loadFromXmlUri(contentUri.toString(), mediaUri = "content://video/42")

        assertEquals(1, result.items.size)
        assertEquals("Saved XML", result.items.single().text)
        assertTrue(result.localXmlUri?.startsWith("file://") == true)
        assertEquals(result.localXmlUri, store["content://video/42"]?.localXmlUri)
        val persistedFiles = File(filesRoot, "danmaku_xml").listFiles().orEmpty()
        assertEquals(1, persistedFiles.size)
        assertTrue(persistedFiles.single().readText().contains("Saved XML"))
    }
}
