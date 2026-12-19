package dev.gyro.core.network.danmaku

import dev.gyro.core.model.DanmakuConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class DandanplayClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: DandanplayClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = DandanplayClient(
            baseClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun buildAuthHeaders_computesExpectedSha256Signature() {
        val headers = DandanplayClient.buildAuthHeaders(
            appId = "myApp",
            appSecret = "mySecret",
            path = "/api/v2/search/episodes",
            timestampSec = 1700000000L,
        )
        val expectedHash = MessageDigest.getInstance("SHA-256")
            .digest("myApp1700000000/api/v2/search/episodesmySecret".toByteArray(Charsets.UTF_8))
        val expectedSig = Base64.getEncoder().encodeToString(expectedHash)

        assertEquals("myApp", headers["X-AppId"])
        assertEquals("1700000000", headers["X-Timestamp"])
        assertEquals(expectedSig, headers["X-Signature"])
    }

    @Test
    fun blankEndpoint_doesNotSendRequestsAndReportsNotConfigured() = runBlocking {
        val config = DanmakuConfig()

        val search = client.searchEpisodes(config, "Test")
        val comments = client.fetchComments(config, episodeId = 1L)

        assertTrue(search is DandanSearchOutcome.Error)
        assertFalse((search as DandanSearchOutcome.Error).authRequired)
        assertTrue(comments is DandanCommentsOutcome.Error)
        assertFalse((comments as DandanCommentsOutcome.Error).authRequired)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun searchEpisodes_sendsCredentialsAndParsesCandidates() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "hasMore": false,
                      "animes": [
                        {
                          "animeId": 101,
                          "animeTitle": "葬送的芙莉莲",
                          "episodes": [
                            {"episodeId": 10101, "episodeTitle": "第1话 冒险的结束"},
                            {"episodeId": 10102, "episodeTitle": "第2话 没必要是魔法"}
                          ]
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val config = DanmakuConfig(
            endpoint = server.url("/").toString().removeSuffix("/"),
            appId = "id1",
            appSecret = "sec1",
        )
        val outcome = client.searchEpisodes(config, "葬送的芙莉莲", episode = 2)
        assertTrue(outcome is DandanSearchOutcome.Success)
        val candidates = (outcome as DandanSearchOutcome.Success).candidates
        assertEquals(2, candidates.size)
        assertEquals(10102L, candidates[1].episodeId)

        val recorded = server.takeRequest()
        assertEquals("/api/v2/search/episodes", recorded.requestUrl?.encodedPath)
        assertEquals("葬送的芙莉莲", recorded.requestUrl?.queryParameter("anime"))
        assertEquals("2", recorded.requestUrl?.queryParameter("episode"))
        assertEquals("id1", recorded.getHeader("X-AppId"))
    }

    @Test
    fun searchEpisodes_maps403ToAuthRequiredError() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"errorMessage":"Missing Authentication Headers"}""")
        )
        val config = DanmakuConfig(endpoint = server.url("/").toString().removeSuffix("/"))
        val outcome = client.searchEpisodes(config, "Test", episode = null)
        assertTrue(outcome is DandanSearchOutcome.Error)
        assertTrue((outcome as DandanSearchOutcome.Error).authRequired)
        assertNull(server.takeRequest().requestUrl?.queryParameter("episode"))
    }

    @Test
    fun fetchComments_parsesDandanJson() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"count":1,"comments":[{"cid":1,"p":"4.5,1,16777215","m":"Hello"}]}""")
        )
        val config = DanmakuConfig(endpoint = server.url("/").toString().removeSuffix("/"))
        val outcome = client.fetchComments(config, 10102L)
        assertTrue(outcome is DandanCommentsOutcome.Success)
        val parseResult = (outcome as DandanCommentsOutcome.Success).result
        assertTrue(parseResult is DanmakuParseResult.Success)
        assertEquals(1, (parseResult as DanmakuParseResult.Success).items.size)
    }
}
