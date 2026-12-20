package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.ClientWriteAbortedException
import dev.gyro.core.network.UpstreamHttpException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class WebDavRangeReaderTest {

    private fun reader() = WebDavRangeReader(
        davClient = WebDavClient(),
        clientFactory = WebDavClientFactory(OkHttpClient()),
        ioDispatcher = Dispatchers.IO,
    )

    private fun sourceFor(server: MockWebServer) = RemoteSource(
        id = "dav-1",
        type = RemoteSourceType.WEBDAV,
        name = "DAV",
        host = server.hostName,
        port = server.port,
    )

    @Test
    fun `fileSize throws UpstreamHttpException with exact status code on failure`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            server.start()

            try {
                reader().fileSize(sourceFor(server), "/secret.mkv")
                fail("Expected UpstreamHttpException")
            } catch (e: UpstreamHttpException) {
                assertEquals(403, e.statusCode)
            }
        }
    }

    @Test
    fun `streamRange wraps client write failure as ClientWriteAbortedException`() {
        MockWebServer().use { server ->
            val body = ByteArray(128 * 1024) { (it % 251).toByte() }
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setBody(okio.Buffer().write(body))
            )
            server.start()

            val brokenOutput = object : OutputStream() {
                override fun write(b: Int) = throw IOException("Broken pipe")
                override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("Broken pipe")
            }

            try {
                reader().streamRange(sourceFor(server), "/video.mkv", 0L, body.size.toLong(), brokenOutput)
                fail("Expected ClientWriteAbortedException")
            } catch (_: ClientWriteAbortedException) {
                // Expected: downstream abort must be distinguished from upstream failure.
            }
        }
    }

    @Test
    fun `streamRange skips start bytes accurately on 200 OK fallback`() {
        MockWebServer().use { server ->
            val payload = ByteArray(100) { it.toByte() }
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(okio.Buffer().write(payload))
            )
            server.start()

            val out = ByteArrayOutputStream()
            val copied = reader().streamRange(sourceFor(server), "/video.mkv", start = 40L, length = 25L, output = out)

            assertEquals(25L, copied)
            assertArrayEquals(payload.copyOfRange(40, 65), out.toByteArray())
        }
    }
    @Test
    fun `probe returns content range size and etag version`() {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-0/100")
                    .setHeader("ETag", "\"abc\"")
                    .setBody("x")
            )
            server.start()

            val probe = reader().probe(sourceFor(server), "/video.mkv")

            assertEquals(100L, probe.sizeBytes)
            assertEquals("\"abc\"", probe.version)
        }
    }
}
