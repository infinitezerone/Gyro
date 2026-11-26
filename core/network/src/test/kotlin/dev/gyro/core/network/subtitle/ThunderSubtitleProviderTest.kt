package dev.gyro.core.network.subtitle

import dev.gyro.core.model.OnlineSubtitleItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThunderSubtitleProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var provider: ThunderSubtitleProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = ThunderSubtitleProvider(
            httpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
            baseUrl = server.url("/").toString(),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun search_stripsVideoExtensionAndParsesDeduplicatedSupportedSubtitles() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "code": 0,
                      "data": [
                        {
                          "gcid": "G1",
                          "cid": "C1",
                          "url": "${server.url("/sub1.ass")}",
                          "ext": "ass",
                          "name": "Interstellar.2014.ass",
                          "simple_name": "简体[ASS]星际穿越",
                          "duration": 9942400,
                          "languages": ["简体"],
                          "score": 4.5
                        },
                        {
                          "gcid": "G2",
                          "cid": "C2",
                          "url": "${server.url("/sub1.ass")}",
                          "ext": "ass",
                          "name": "Duplicate.ass",
                          "simple_name": "Duplicate"
                        },
                        {
                          "gcid": "G3",
                          "cid": "C3",
                          "url": "${server.url("/sub2.sup")}",
                          "ext": "sup",
                          "name": "Unsupported.sup",
                          "simple_name": "Unsupported"
                        },
                        {
                          "gcid": "G4",
                          "cid": "C4",
                          "url": "${server.url("/sub3.srt")}",
                          "ext": "",
                          "name": "Interstellar.en.srt",
                          "simple_name": "",
                          "languages": ["English", ""]
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val results = provider.search("  Interstellar.2014.1080p.mkv  ")

        val recorded = server.takeRequest()
        assertEquals("/oracle/subtitle", recorded.requestUrl?.encodedPath)
        assertEquals("Interstellar.2014.1080p", recorded.requestUrl?.queryParameter("name"))

        assertEquals(2, results.size)
        assertEquals("C1", results[0].id)
        assertEquals("简体[ASS]星际穿越", results[0].title)
        assertEquals("Interstellar.2014.ass", results[0].fileName)
        assertEquals("ass", results[0].extension)
        assertEquals(listOf("简体"), results[0].languages)
        assertEquals("Thunder", results[0].sourceName)
        assertEquals(9942400L, results[0].durationMs)
        assertEquals(4.5, results[0].score, 0.001)

        assertEquals("C4", results[1].id)
        assertEquals("Interstellar.en.srt", results[1].title)
        assertEquals("srt", results[1].extension)
        assertEquals(listOf("English"), results[1].languages)
    }

    @Test
    fun download_writesSubtitlePayloadAndRejectsEmptyOrErrorResponses() = runBlocking {
        val subtitleContent = "1\n00:00:01,000 --> 00:00:03,000\nHello Gyro\n"
        server.enqueue(MockResponse().setResponseCode(200).setBody(subtitleContent))

        val item = OnlineSubtitleItem(
            id = "C1",
            title = "Hello",
            fileName = "hello.srt",
            extension = "srt",
            languages = listOf("en"),
            downloadUrl = server.url("/hello.srt").toString(),
            sourceName = "Thunder",
        )
        val outFile = File(tempFolder.root, "hello.srt")
        assertTrue(provider.download(item, outFile))
        assertEquals(subtitleContent, outFile.readText())

        server.enqueue(MockResponse().setResponseCode(404))
        val failFile = File(tempFolder.root, "fail.srt")
        assertFalse(provider.download(item.copy(downloadUrl = server.url("/fail.srt").toString()), failFile))
        assertFalse(failFile.exists())

        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val emptyFile = File(tempFolder.root, "empty.srt")
        assertFalse(provider.download(item.copy(downloadUrl = server.url("/empty.srt").toString()), emptyFile))
        assertFalse(emptyFile.exists())
    }
}
