package dev.gyro.core.a2ui.remote

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.model.processor.processInput
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import dev.gyro.core.a2ui.poster.POSTER_WALL_CATALOG_ID
import dev.gyro.core.a2ui.poster.gyroPosterWallCatalog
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
 * The point of A2UI: the layout comes from outside the app. This fetches a v1.0 payload from a
 * real HTTP endpoint (`python3 -m http.server` on the host, reached through `adb reverse`), translates it, and renders whatever the endpoint sent.
 *
 * Requires the stub server to be running; see `core/a2ui/README.md` for the command.
 */
@OptIn(ExperimentalTestApi::class)
class RemoteSurfaceTest {

    @Test
    fun rendersASurfaceFetchedFromAnAgentEndpoint() = runComposeUiTest {
        val feed = A2uiRemoteFeed.fetch(ENDPOINT, POSTER_WALL_CATALOG_ID)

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

            // Keep a PNG of the remote payload so the result can be inspected without the test.
            val bitmap = onRoot().captureToImage().asAndroidBitmap()
            val dir = InstrumentationRegistry.getInstrumentation()
                .targetContext.getExternalFilesDir(null)
            File(dir, "remote-surface.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            pump.cancel()
            scope.cancel()
        }
    }

    private companion object {
        const val ENDPOINT = "http://127.0.0.1:8080/poster-wall.jsonl"
    }
}
