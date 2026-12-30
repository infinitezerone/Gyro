package dev.gyro.core.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StreamUrlProbeTest {

    private lateinit var server: MockWebServer
    private lateinit var prober: DefaultStreamUrlProber

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        prober = DefaultStreamUrlProber(
            baseHttpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun probe_headVideoContentType_returnsOkAndSendsHeaders() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "video/mp4"),
        )

        val result = prober.probe(
            url = server.url("/emby/Items/42/Download").toString(),
            headers = mapOf("Authorization" to "Bearer token123"),
        )

        assertEquals(StreamProbeResult.Ok, result)
        val recorded = server.takeRequest()
        assertEquals("HEAD", recorded.method)
        assertEquals("Bearer token123", recorded.getHeader("Authorization"))
    }

    @Test
    fun probe_head405_fallsBackToGetRangeAndDetectsHtml() = runTest {
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<"),
        )

        val result = prober.probe(server.url("/watch/123").toString())

        assertEquals(StreamProbeResult.NotMediaHtml("text/html"), result)
        assertEquals("HEAD", server.takeRequest().method)
        val fallback = server.takeRequest()
        assertEquals("GET", fallback.method)
        assertEquals("bytes=0-0", fallback.getHeader("Range"))
    }

    @Test
    fun probe_head403_fallsBackToGetRangeAndSucceeds() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "video/mp4")
                .setHeader("Content-Range", "bytes 0-0/1024")
                .setBody("x"),
        )

        val result = prober.probe(server.url("/signed/video.mp4").toString())

        assertEquals(StreamProbeResult.Ok, result)
        assertEquals("HEAD", server.takeRequest().method)
        val fallback = server.takeRequest()
        assertEquals("GET", fallback.method)
        assertEquals("bytes=0-0", fallback.getHeader("Range"))
    }

    @Test
    fun probe_head400_fallsBackToGetRangeAndReturnsMetadata() = runTest {
        server.enqueue(MockResponse().setResponseCode(400))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "video/mp4")
                .setHeader("Content-Range", "bytes 0-0/4096")
                .setBody("x"),
        )

        val meta = prober.probeMetadata(server.url("/oss/signed.mp4").toString())

        assertEquals(StreamMetadataProbe("video/mp4", 4096L), meta)
        assertEquals("HEAD", server.takeRequest().method)
        val fallback = server.takeRequest()
        assertEquals("GET", fallback.method)
        assertEquals("bytes=0-0", fallback.getHeader("Range"))
    }

    @Test
    fun probe_httpError_returnsHttpErrorCode() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(403))

        val result = prober.probe(server.url("/private/stream").toString())

        assertEquals(StreamProbeResult.HttpError(403), result)
        assertEquals("HEAD", server.takeRequest().method)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun probe_invalidUrl_returnsNetworkError() = runTest {
        val result = prober.probe("not a valid url")

        assertTrue(result is StreamProbeResult.NetworkError)
    }

    @Test
    fun probeMetadata_headAndRangeFallback_extractsMimeAndTotalBytes() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "video/mp4; charset=binary")
                .setHeader("Content-Length", "10485760"),
        )
        val headMeta = prober.probeMetadata(server.url("/clip.mp4").toString())
        assertEquals(StreamMetadataProbe("video/mp4", 10_485_760L), headMeta)

        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "video/webm")
                .setHeader("Content-Range", "bytes 0-0/20971520")
                .setBody("x"),
        )
        val rangeMeta = prober.probeMetadata(server.url("/clip.webm").toString())
        assertEquals(StreamMetadataProbe("video/webm", 20_971_520L), rangeMeta)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html"),
        )
        assertEquals(null, prober.probeMetadata(server.url("/page").toString()))
    }
}
