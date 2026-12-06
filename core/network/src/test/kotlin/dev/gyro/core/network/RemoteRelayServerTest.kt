package dev.gyro.core.network

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteRelayServerTest {

    @Test
    fun `parseRange handles standard, open-ended, suffix, and invalid ranges`() {
        assertEquals(0L to 999L, RemoteRelayServer.parseRange(null, 1000L))
        assertEquals(100L to 499L, RemoteRelayServer.parseRange("bytes=100-499", 1000L))
        assertEquals(250L to 999L, RemoteRelayServer.parseRange("bytes=250-", 1000L))
        assertEquals(500L to 999L, RemoteRelayServer.parseRange("bytes=-500", 1000L))
        assertEquals(0L to 999L, RemoteRelayServer.parseRange("bytes=-5000", 1000L))

        assertNull(RemoteRelayServer.parseRange("bytes=500-100", 1000L))
        assertNull(RemoteRelayServer.parseRange("bytes=1000-", 1000L))
        assertNull(RemoteRelayServer.parseRange("bytes=-0", 1000L))
    }

    @Test
    fun `decodeUrlPath preserves plus and decodes percent-encoded spaces`() {
        assertEquals(
            "Movies/My Movie + Extra (2026).mkv",
            RemoteRelayServer.decodeUrlPath("Movies/My%20Movie%20%2B%20Extra%20%282026%29.mkv"),
        )
        assertEquals(
            "Clip + 1.mp4",
            RemoteRelayServer.decodeUrlPath("Clip%20+%201.mp4"),
        )
    }

    @Test
    fun `HEAD skips streamRange and repeated Range GETs reuse cached fileSize`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relay = RemoteRelayServer(scope, Dispatchers.IO)
        val payload = "0123456789ABCDEF".toByteArray(Charsets.US_ASCII)
        val fileSizeCalls = AtomicInteger(0)
        val streamCalls = AtomicInteger(0)
        val requestedPaths = mutableListOf<String>()

        val reader = object : RemoteRangeReader {
            override fun fileSize(source: RemoteSource, path: String): Long {
                fileSizeCalls.incrementAndGet()
                requestedPaths += path
                return payload.size.toLong()
            }

            override fun streamRange(
                source: RemoteSource,
                path: String,
                start: Long,
                length: Long,
                output: OutputStream,
            ): Long {
                streamCalls.incrementAndGet()
                output.write(payload, start.toInt(), length.toInt())
                return length
            }
        }

        val source = RemoteSource(
            id = "smb-1",
            type = RemoteSourceType.SMB,
            name = "NAS",
            host = "192.168.1.10",
            port = 445,
            params = RemoteSourceParams.Smb(share = "media"),
        )

        try {
            val baseUrl = relay.ensureStarted(source, reader)
            val url = "$baseUrl/Dir/My%20Video%20%2B%201.mkv"
            val client = OkHttpClient()

            client.newCall(Request.Builder().url(url).head().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("video/x-matroska", resp.header("Content-Type"))
                assertEquals(payload.size.toString(), resp.header("Content-Length"))
                assertEquals(0, streamCalls.get())
            }

            client.newCall(
                Request.Builder().url(url).header("Range", "bytes=2-5").build()
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("bytes 2-5/16", resp.header("Content-Range"))
                assertEquals("2345", resp.body!!.string())
            }

            client.newCall(
                Request.Builder().url(url).header("Range", "bytes=-4").build()
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("bytes 12-15/16", resp.header("Content-Range"))
                assertEquals("CDEF", resp.body!!.string())
            }

            assertEquals(1, fileSizeCalls.get())
            assertEquals(2, streamCalls.get())
            assertEquals(listOf("Dir/My Video + 1.mkv"), requestedPaths)

            relay.stopIfSource("other-source")
            val stillRunningUrl = "$baseUrl/Dir/My%20Video%20%2B%201.mkv"
            client.newCall(Request.Builder().url(stillRunningUrl).head().build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }

            relay.stopIfSource("smb-1")
            val stoppedResult = runCatching {
                client.newCall(Request.Builder().url(stillRunningUrl).head().build()).execute()
            }
            assertEquals(true, stoppedResult.isFailure)
        } finally {
            relay.stop()
            scope.cancel()
        }
    }

    @Test
    fun `fileSize upstream errors return mapped HTTP status codes instead of silent close`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relay = RemoteRelayServer(scope, Dispatchers.IO)
        var nextError: Exception = UpstreamHttpException(403, "Forbidden")
        val reader = object : RemoteRangeReader {
            override fun fileSize(source: RemoteSource, path: String): Long = throw nextError
            override fun streamRange(
                source: RemoteSource,
                path: String,
                start: Long,
                length: Long,
                output: OutputStream,
            ): Long = 0L
        }
        val source = RemoteSource(
            id = "dav-err",
            type = RemoteSourceType.WEBDAV,
            name = "DAV",
            host = "127.0.0.1",
            port = 80,
        )
        try {
            val baseUrl = relay.ensureStarted(source, reader)
            val client = OkHttpClient()
            val url = "$baseUrl/movie.mkv"

            client.newCall(Request.Builder().url(url).head().build()).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            nextError = java.io.IOException("connection reset")
            client.newCall(Request.Builder().url(url).head().build()).execute().use { resp ->
                assertEquals(502, resp.code)
            }
        } finally {
            relay.stop()
            scope.cancel()
        }
    }

    @Test
    fun `stop closes active in-flight streaming connections`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relay = RemoteRelayServer(scope, Dispatchers.IO)
        val streamStarted = java.util.concurrent.CountDownLatch(1)
        val reader = object : RemoteRangeReader {
            override fun fileSize(source: RemoteSource, path: String): Long = 1024L
            override fun streamRange(
                source: RemoteSource,
                path: String,
                start: Long,
                length: Long,
                output: OutputStream,
            ): Long {
                streamStarted.countDown()
                Thread.sleep(10_000L)
                return 0L
            }
        }
        val source = RemoteSource(
            id = "smb-hang",
            type = RemoteSourceType.SMB,
            name = "SMB",
            host = "192.168.1.10",
            port = 445,
        )
        try {
            val baseUrl = relay.ensureStarted(source, reader)
            val client = OkHttpClient()
            val call = client.newCall(Request.Builder().url("$baseUrl/hang.mkv").build())
            val result = java.util.concurrent.CompletableFuture<Throwable?>()
            Thread {
                result.complete(runCatching { call.execute().use { it.body?.string() } }.exceptionOrNull())
            }.start()

            assertEquals(true, streamStarted.await(3, java.util.concurrent.TimeUnit.SECONDS))
            relay.stop()

            val failure = result.get(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(true, failure != null)
        } finally {
            relay.stop()
            scope.cancel()
        }
    }
}
