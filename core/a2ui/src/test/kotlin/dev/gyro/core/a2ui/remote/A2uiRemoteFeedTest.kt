package dev.gyro.core.a2ui.remote

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the client actually puts on the wire. The rendering half of the remote path needs a
 * device (it parses with `android.util.JsonReader`), so it lives in the instrumented test.
 */
class A2uiRemoteFeedTest {

    private val catalog = "https://gyro.dev/catalogs/media/poster-wall/v1/catalog.json"

    @Test
    fun forwardsTheQueryAsAnEncodedQParameter() = withStub { url, requests ->
        runBlocking { A2uiRemoteFeed.fetch(url, catalog, "gyro test") }

        val requestLine = requests.single()
        assertTrue("expected q=gyro+test, got: $requestLine", requestLine.contains("q=gyro+test"))
    }

    @Test
    fun omitsTheQueryWhenItIsBlank() = withStub { url, requests ->
        runBlocking { A2uiRemoteFeed.fetch(url, catalog, "   ") }

        assertFalse(requests.single().contains("q="))
    }

    @Test
    fun keepsAnExistingQueryStringIntact() = withStub { url, requests ->
        runBlocking { A2uiRemoteFeed.fetch("$url?session=abc", catalog, "x") }

        val requestLine = requests.single()
        assertTrue("expected both params, got: $requestLine", requestLine.contains("session=abc"))
        assertTrue("expected & separator, got: $requestLine", requestLine.contains("&q=x"))
    }

    private fun withStub(block: (url: String, requests: List<String>) -> Unit) {
        StubServer().use { stub ->
            block(stub.url, stub.requests)
        }
    }
}

/** Answers every GET with an empty 200 and records the request line. */
private class StubServer : Closeable {

    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))

    val requests = mutableListOf<String>()

    val url: String
        get() = "http://127.0.0.1:${server.localPort}/wall.jsonl"

    private val worker = thread(isDaemon = true, name = "stub-server") {
        while (!server.isClosed) {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    reader.readLine()?.let { synchronized(requests) { requests += it } }
                    while (true) {
                        val header = reader.readLine() ?: break
                        if (header.isEmpty()) break
                    }
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        flush()
                    }
                }
            }
        }
    }

    override fun close() {
        server.close()
        worker.join(1_000)
    }
}
