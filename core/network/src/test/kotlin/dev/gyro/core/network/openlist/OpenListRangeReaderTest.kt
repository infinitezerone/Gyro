package dev.gyro.core.network.openlist

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.testing.time.FakeGyroClock
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenListRangeReaderTest {

    @Test
    fun `fileSize and streamRange forward all upstream headers from fs get`() {
        val payload = "0123456789ABCDEF".toByteArray()
        MockWebServer().use { upstreamServer ->
            MockWebServer().use { apiServer ->
                val recordedRangeHeaders = mutableListOf<RecordedRequest>()
                upstreamServer.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        recordedRangeHeaders += request
                        val range = request.getHeader("Range") ?: ""
                        return if (range == "bytes=0-0") {
                            MockResponse()
                                .setResponseCode(206)
                                .setHeader("Content-Range", "bytes 0-0/${payload.size}")
                                .setBody("0")
                        } else {
                            MockResponse()
                                .setResponseCode(206)
                                .setHeader("Content-Range", "bytes 4-9/${payload.size}")
                                .setBody("456789")
                        }
                    }
                }
                apiServer.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                        "/api/fs/get" -> MockResponse().setBody(
                            """
                            {
                              "code": 200,
                              "message": "success",
                              "data": {
                                "name": "video.mkv",
                                "size": ${payload.size},
                                "is_dir": false,
                                "raw_url": "${upstreamServer.url("/cdn/video.mkv")}",
                                "header": {
                                  "Authorization": "Bearer cdntoken",
                                  "Cookie": "sid=xyz"
                                }
                              }
                            }
                            """.trimIndent()
                        )
                        else -> MockResponse().setResponseCode(404)
                    }
                }

                val source = RemoteSource(
                    id = "ol-range-1",
                    type = RemoteSourceType.OPENLIST,
                    name = "OpenList",
                    host = apiServer.hostName,
                    port = apiServer.port,
                    isAnonymous = true,
                    params = RemoteSourceParams.OpenList(),
                )
                val reader = OpenListRangeReader(OpenListClient(OkHttpClient()))

                val size = reader.fileSize(source, "/video.mkv")
                assertEquals(payload.size.toLong(), size)

                val out = ByteArrayOutputStream()
                val read = reader.streamRange(source, "/video.mkv", start = 4L, length = 6L, output = out)
                assertEquals(6L, read)
                assertArrayEquals("456789".toByteArray(), out.toByteArray())

                assertEquals(2, recordedRangeHeaders.size)
                recordedRangeHeaders.forEach { req ->
                    assertEquals("Bearer cdntoken", req.getHeader("Authorization"))
                    assertEquals("sid=xyz", req.getHeader("Cookie"))
                }
                assertEquals("bytes=0-0", recordedRangeHeaders[0].getHeader("Range"))
                assertEquals("bytes=4-9", recordedRangeHeaders[1].getHeader("Range"))
            }
        }
    }

    @Test
    fun `resolveInfo reuses cached metadata within TTL and refreshes once FakeGyroClock expires it`() {
        val fsGetCalls = AtomicInteger(0)
        MockWebServer().use { upstreamServer ->
            MockWebServer().use { apiServer ->
                upstreamServer.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse()
                            .setResponseCode(206)
                            .setHeader("Content-Range", "bytes 0-3/16")
                            .setBody("0123")
                }
                apiServer.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                        "/api/fs/get" -> {
                            fsGetCalls.incrementAndGet()
                            MockResponse().setBody(
                                """
                                {
                                  "code": 200,
                                  "message": "success",
                                  "data": {
                                    "name": "video.mkv",
                                    "size": 16,
                                    "is_dir": false,
                                    "raw_url": "${upstreamServer.url("/cdn/video.mkv")}",
                                    "header": {}
                                  }
                                }
                                """.trimIndent()
                            )
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }

                val clock = FakeGyroClock(initialEpochMs = 1_000L)
                val reader = OpenListRangeReader(OpenListClient(OkHttpClient()), clock = clock)
                val source = RemoteSource(
                    id = "ol-ttl-1",
                    type = RemoteSourceType.OPENLIST,
                    name = "OpenList",
                    host = apiServer.hostName,
                    port = apiServer.port,
                    isAnonymous = true,
                    params = RemoteSourceParams.OpenList(),
                )

                reader.streamRange(source, "/video.mkv", start = 0L, length = 4L, output = ByteArrayOutputStream())
                assertEquals(1, fsGetCalls.get())

                clock.advanceBy(59_000L)
                reader.streamRange(source, "/video.mkv", start = 0L, length = 4L, output = ByteArrayOutputStream())
                assertEquals(1, fsGetCalls.get())

                clock.advanceBy(1_000L)
                reader.streamRange(source, "/video.mkv", start = 0L, length = 4L, output = ByteArrayOutputStream())
                assertEquals(2, fsGetCalls.get())
            }
        }
    }
}
