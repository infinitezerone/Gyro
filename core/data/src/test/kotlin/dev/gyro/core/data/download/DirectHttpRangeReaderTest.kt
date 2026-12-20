package dev.gyro.core.data.download

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class DirectHttpRangeReaderTest {

    private lateinit var server: MockWebServer
    private val body = ByteArray(350_000) { (it % 251).toByte() }
    private val client = OkHttpClient.Builder().build()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = rangeDispatcher(body)
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun reader(headers: Map<String, String> = emptyMap()) = DirectHttpRangeReader(
        url = server.url("/video.mp4").toString(),
        headers = headers,
        client = client,
        ioDispatcher = Dispatchers.IO,
    )

    private fun rangeDispatcher(payload: ByteArray, ignoreRange: Boolean = false) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (ignoreRange) return MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
            val range = request.getHeader("Range").orEmpty().removePrefix("bytes=")
            val start = range.substringBefore('-').toLongOrNull() ?: 0L
            val end = range.substringAfter('-').toLongOrNull()?.coerceAtMost(payload.lastIndex.toLong())
                ?: payload.lastIndex.toLong()
            val from = start.coerceIn(0, payload.size.toLong()).toInt()
            val to = (end + 1).coerceIn(from.toLong(), payload.size.toLong()).toInt()
            return MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes $from-${to - 1}/${payload.size}")
                .setHeader("ETag", "\"etag-v1\"")
                .setBody(Buffer().write(payload.copyOfRange(from, to)))
        }
    }

    @Test
    fun snapshot_returnsSizeAndVersion() = runBlocking {
        val snapshot = reader().snapshot()
        assertEquals(body.size.toLong(), snapshot.totalBytes)
        assertEquals("\"etag-v1\"", snapshot.version)
        assertEquals("bytes=0-0", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun read_returnsWholeBodyFromSingleStreamingRequest() = runBlocking {
        val chunks = reader().read(0L, body.size.toLong()).toList()
        assertArrayEquals(body, chunks.fold(ByteArray(0)) { acc, it -> acc + it })
        assertTrue(chunks.size > 1)
        assertEquals(1, server.requestCount)
        assertNull(server.takeRequest().getHeader("Range"))
    }

    @Test
    fun read_honoursOffsetLengthAndSendsCustomHeaders() = runBlocking {
        val chunks = reader(mapOf("User-Agent" to "GyroTest", "Referer" to "https://example.test/list.m3u"))
            .read(123L, 456L)
            .toList()
        assertArrayEquals(body.copyOfRange(123, 579), chunks.fold(ByteArray(0)) { acc, it -> acc + it })
        val request = server.takeRequest()
        assertEquals("bytes=123-", request.getHeader("Range"))
        assertEquals("GyroTest", request.getHeader("User-Agent"))
        assertEquals("https://example.test/list.m3u", request.getHeader("Referer"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun read_fallsBackWhenServerIgnoresRange() = runBlocking {
        server.dispatcher = rangeDispatcher(body, ignoreRange = true)
        val chunks = reader().read(100L, 50L).toList()
        assertArrayEquals(body.copyOfRange(100, 150), chunks.fold(ByteArray(0)) { acc, it -> acc + it })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun read_returnsNothingOn416() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(416)
        }
        val chunks = reader().read(1_000L, 50L).toList()
        assertTrue(chunks.isEmpty())
    }

    @Test
    fun cancellingAfterFirstChunk_stopsReading() = runBlocking {
        val first = reader().read(0L, body.size.toLong()).take(1).toList()
        assertEquals(1, first.size)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun snapshot_readsContentDispositionAndContentType() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-0/${body.size}")
                    .setHeader(
                        "Content-Disposition",
                        "attachment; filename=\"fallback.mp4\"; filename*=UTF-8''%E7%94%B5%E5%BD%B1.mkv",
                    )
                    .setHeader("Content-Type", "video/x-matroska")
                    .setBody(Buffer().write(body.copyOfRange(0, 1)))
        }

        val snapshot = reader().snapshot()

        assertEquals("电影.mkv", snapshot.suggestedFileName)
        assertEquals("mkv", snapshot.suggestedExtension)
    }

    @Test
    fun snapshot_parsesQuotedContentDispositionFilenameAndContentType() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-0/${body.size}")
                    .setHeader("Content-Disposition", "attachment; filename=\"my clip.mp4\"")
                    .setHeader("Content-Type", "video/mp4; charset=binary")
                    .setBody(Buffer().write(body.copyOfRange(0, 1)))
        }

        val snapshot = reader().snapshot()

        assertEquals("my clip.mp4", snapshot.suggestedFileName)
        assertEquals("mp4", snapshot.suggestedExtension)
    }

    @Test
    fun snapshot_nonSuccessThrowsHttpError() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(403)
        }
        try {
            reader().snapshot()
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("403"))
        }
    }
}
