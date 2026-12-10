package dev.gyro.core.a2ui

import androidx.a2ui.compose.ui.testing.A2uiTestController
import androidx.a2ui.compose.ui.testing.A2uiTestSurface
import androidx.a2ui.model.protocol.A2uiComponentPayload
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import androidx.compose.material3.a2ui.catalog.materialA2uiBasicCatalogV1
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

/**
 * Proves the official renderer path works on a device: a catalog plus an agent-shaped
 * component tree renders real Compose pixels. `A2uiTestController` drives the real
 * `A2uiMessageProcessor`, so this exercises the engine rather than a stub.
 */
@OptIn(ExperimentalTestApi::class)
class A2uiSurfaceRenderTest {

    @Test
    fun basicCatalogRendersTextFromAnAgentPayload() = runComposeUiTest {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // Media renderers are host-supplied by design; this test only exercises text.
        val catalog = materialA2uiBasicCatalogV1(
            image = MaterialA2uiBasicCatalogV1Defaults.image { _, _, _, _, _ -> },
            video = MaterialA2uiBasicCatalogV1Defaults.video { _, _, _ -> },
            audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer { _, _, _, _ -> },
            functions = androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1.Functions(context),
        )

        val controller = A2uiTestController(
            catalog = catalog,
            initialComponents = listOf(
                A2uiComponentPayload(
                    id = "root",
                    type = "Column",
                    properties = mapOf("children" to listOf("t1", "t2")),
                ),
                A2uiComponentPayload(
                    id = "t1",
                    type = "Text",
                    properties = mapOf("text" to "A2UI on device"),
                ),
                A2uiComponentPayload(
                    id = "t2",
                    type = "Text",
                    properties = mapOf("text" to mapOf("path" to "/greeting")),
                ),
            ),
            initialData = mapOf("greeting" to "Namaste"),
        )

        val surface = controller.start()
        setContent { A2uiTestSurface(surface) }

        waitForIdle()
        controller.waitForIdle()

        onNodeWithText("A2UI on device").assertIsDisplayed()
        // The second line resolves through the data model, not a literal.
        onNodeWithText("Namaste").assertIsDisplayed()
    }
}
