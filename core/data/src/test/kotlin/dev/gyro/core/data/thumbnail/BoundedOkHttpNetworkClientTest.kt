package dev.gyro.core.data.thumbnail

import coil3.network.NetworkRequest
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BoundedOkHttpNetworkClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun executeRequest_readsSmallImageBody() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "image/jpeg")
                .setBody("jpeg-bytes"),
        )
        val client = BoundedOkHttpNetworkClient(OkHttpClient(), maxBytes = 1024L)

        val payload = client.executeRequest(NetworkRequest(url = server.url("/thumb.jpg").toString())) { response ->
            val buffer = Buffer()
            response.body!!.writeTo(buffer)
            assertEquals(200, response.code)
            buffer.readUtf8()
        }

        assertEquals("jpeg-bytes", payload)
    }

    @Test
    fun executeRequest_rejectsVideoResponseBeforeReadingBody() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "video/mp4")
                .setBody("pretend-video-stream"),
        )
        val client = BoundedOkHttpNetworkClient(OkHttpClient(), maxBytes = 1024L)

        val error = runCatching {
            client.executeRequest(NetworkRequest(url = server.url("/movie.mp4").toString())) { it.code }
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertTrue(error!!.message.orEmpty().contains("non-image"))
    }

    @Test
    fun executeRequest_rejectsOversizedChunkedBody() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "image/jpeg")
                .setChunkedBody("x".repeat(128), 16),
        )
        val client = BoundedOkHttpNetworkClient(OkHttpClient(), maxBytes = 32L)

        val error = runCatching {
            client.executeRequest(NetworkRequest(url = server.url("/big.jpg").toString())) { response ->
                val buffer = Buffer()
                response.body!!.writeTo(buffer)
            }
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertTrue(error!!.message.orEmpty().contains("exceeded"))
    }
}
