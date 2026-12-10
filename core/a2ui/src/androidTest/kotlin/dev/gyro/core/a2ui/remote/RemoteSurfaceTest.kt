package dev.gyro.core.a2ui.remote

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.model.processor.processInput
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import dev.gyro.core.a2ui.poster.POSTER_WALL_CATALOG_ID
import dev.gyro.core.a2ui.poster.gyroPosterWallCatalog
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The point of A2UI: the layout comes from outside the app.
 *
 * The agent is stubbed in-process rather than pointed at a server someone has to start by hand:
 * a test that only passes when a `python3 -m http.server` happens to be running on the host is
 * not a test, it is a ritual.
 */
@OptIn(ExperimentalTestApi::class)
class RemoteSurfaceTest {

    @Test
    fun rendersASurfaceFetchedFromAnAgentEndpoint() = runComposeUiTest {
        StubAgent(PAYLOAD).use { agent ->
            val feed = A2uiRemoteFeed.fetch(agent.url, POSTER_WALL_CATALOG_ID)

            // The payload is v1.0 with an inline component tree, so the translator must split it.
            assertEquals(emptyList<String>(), feed.unsupported)
            assertTrue("expected createSurface plus the inlined tree", feed.messages.size >= 2)

            val processor = A2uiMessageProcessor(catalogs = listOf(gyroPosterWallCatalog()))
            val parser = A2uiMessageParser()
            val scope = CoroutineScope(Dispatchers.Default)
            val pump = scope.launch { processor.collectMessages() }
            try {
                feed.messages.forEach { processor.processInput(parser, it) }
                val surface = withTimeout(5_000) {
                    processor.activeSurfaces.first { it.isNotEmpty() }
                }.first()

                setContent { A2uiSurface(surfaceModel = surface, modifier = Modifier.fillMaxSize()) }

                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText("From the network").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("From the network").assertIsDisplayed()
                onNodeWithText("Second remote poster").assertIsDisplayed()
                // Duration came from the remote payload too, not from any local constant.
                onNodeWithText("0:45").assertIsDisplayed()
            } finally {
                pump.cancel()
                scope.cancel()
            }
        }
    }

    private companion object {
        /**
         * v1.0, inline surface, `@path` bindings — the shape a real agent emits.
         *
         * Collapsed to one line on purpose: the wire format is JSONL, one message per line, so
         * pretty-printing this would ship seven unparseable fragments.
         */
        val PAYLOAD = """
            {"version":"1.0","createSurface":{
              "surfaceId":"remote:demo",
              "catalogId":"$POSTER_WALL_CATALOG_ID",
              "components":[
                {"id":"root","component":"PosterWall","columns":2,"children":["p1","p2"]},
                {"id":"p1","component":"MediaPoster","mediaId":"r1","title":"From the network","duration":"1:23"},
                {"id":"p2","component":"MediaPoster","mediaId":"r2","title":"Second remote poster","duration":"0:45"}
              ]}}
        """.trimIndent().replace("\n", "") + "\n"
    }
}

/**
 * Serves [body] over loopback on an ephemeral port, once per connection, until closed.
 *
 * Records the raw request line so a test can assert what the client actually asked for.
 */
internal class StubAgent(private val body: String) : Closeable {

    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))

    val requests = mutableListOf<String>()

    val url: String
        get() = "http://127.0.0.1:${server.localPort}/wall.jsonl"

    private val worker = thread(isDaemon = true, name = "stub-agent") {
        while (!server.isClosed) {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    reader.readLine()?.let { line ->
                        synchronized(requests) { requests += line }
                    }
                    // Drain the headers; the body is irrelevant to a GET.
                    while (true) {
                        val header = reader.readLine() ?: break
                        if (header.isEmpty()) break
                    }
                    val payload = body.toByteArray()
                    socket.getOutputStream().apply {
                        write(
                            (
                                "HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: application/x-ndjson\r\n" +
                                    "Content-Length: ${payload.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                                ).toByteArray(),
                        )
                        write(payload)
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
