package dev.gyro.core.network.cast

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteRangeReader
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CastMediaServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `serves local file with HEAD, byte Range, DLNA headers, and rejects wrong token`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = CastMediaServer(
            context = null,
            appScope = scope,
            ioDispatcher = Dispatchers.IO,
            baseHttpClient = OkHttpClient(),
            lanAddressProvider = { "127.0.0.1" },
        )
        val file = tempFolder.newFile("Episode 01.mkv").apply {
            writeBytes("ABCDEFGHIJKLMNOP".toByteArray(Charsets.US_ASCII))
        }
        val subFile = tempFolder.newFile("Episode 01.srt").apply {
            writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
        }
        val client = OkHttpClient()

        try {
            val urls = server.startServingSession(
                streamSource = CastStreamSource.LocalFile(filePath = file.absolutePath, fileName = file.name),
                subtitleFilePath = subFile.absolutePath,
            )
            val url = urls.mediaUrl!!
            val subUrl = urls.subtitleUrl!!
            assertTrue(url.startsWith("http://127.0.0.1:"))
            assertTrue(subUrl.contains("/sub/"))
            assertEquals("application/x-subrip", urls.subtitleMimeType)

            client.newCall(Request.Builder().url(subUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("application/x-subrip", resp.header("Content-Type"))
                assertTrue(resp.body!!.string().contains("Hello"))
            }

            client.newCall(Request.Builder().url(url).head().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("video/x-matroska", resp.header("Content-Type"))
                assertEquals("16", resp.header("Content-Length"))
                assertEquals("Streaming", resp.header("transferMode.dlna.org"))
            }

            client.newCall(
                Request.Builder().url(url).header("Range", "bytes=4-9").build()
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("bytes 4-9/16", resp.header("Content-Range"))
                assertEquals("EFGHIJ", resp.body!!.string())
            }

            val badTokenUrl = url.replaceAfterLast(':', url.substringAfterLast(':').substringBefore('/') + "/wrongtoken/Episode.mkv")
            client.newCall(Request.Builder().url(badTokenUrl).head().build()).execute().use { resp ->
                assertEquals(403, resp.code)
            }
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun `serves RemoteRangeReader and ProxiedHttp with custom headers`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val upstream = MockWebServer()
        upstream.start()
        val server = CastMediaServer(
            context = null,
            appScope = scope,
            ioDispatcher = Dispatchers.IO,
            baseHttpClient = OkHttpClient(),
            lanAddressProvider = { "127.0.0.1" },
        )
        val client = OkHttpClient()
        val remotePayload = "0123456789".toByteArray(Charsets.US_ASCII)
        val reader = object : RemoteRangeReader {
            override fun fileSize(source: RemoteSource, path: String): Long = remotePayload.size.toLong()
            override fun streamRange(
                source: RemoteSource,
                path: String,
                start: Long,
                length: Long,
                output: OutputStream,
            ): Long {
                output.write(remotePayload, start.toInt(), length.toInt())
                return length
            }
        }
        val source = RemoteSource(
            id = "smb-1",
            type = RemoteSourceType.SMB,
            name = "NAS",
            host = "192.168.1.10",
            port = 445,
            params = RemoteSourceParams.Smb("share"),
        )

        try {
            val remoteUrl = server.startServing(
                CastStreamSource.Remote(source, reader, "movies/clip.mp4", "clip.mp4"),
            )
            client.newCall(
                Request.Builder().url(remoteUrl).header("Range", "bytes=3-6").build()
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("3456", resp.body!!.string())
            }

            upstream.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Range", "bytes 0-0/12")
                    .setBody("H")
            )
            upstream.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Range", "bytes 2-5/12")
                    .setBody("lloW")
            )
            val proxiedUrl = server.startServing(
                CastStreamSource.ProxiedHttp(
                    url = upstream.url("/video.mp4").toString(),
                    headers = mapOf("Authorization" to "Bearer secret", "Referer" to "https://example.com"),
                    fileName = "video.mp4",
                )
            )
            client.newCall(
                Request.Builder().url(proxiedUrl).header("Range", "bytes=2-5").build()
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("lloW", resp.body!!.string())
            }
            upstream.takeRequest()
            val secondReq = upstream.takeRequest()
            assertEquals("Bearer secret", secondReq.getHeader("Authorization"))
            assertEquals("https://example.com", secondReq.getHeader("Referer"))
        } finally {
            server.stop()
            upstream.shutdown()
            scope.cancel()
        }
    }
}
