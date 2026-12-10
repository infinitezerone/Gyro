package dev.gyro.core.a2ui.poster

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import dev.gyro.core.model.VideoMediaItem
import org.junit.Test

/**
 * End-to-end check of the poster wall on a device: the local producer emits real A2UI
 * messages, the stock processor validates them, and `A2uiSurface` paints the result.
 */
@OptIn(ExperimentalTestApi::class)
class MediaPosterWallTest {

    private fun video(id: Long, name: String, minutes: Long) = VideoMediaItem(
        id = id,
        uriString = "content://media/external/video/media/$id",
        displayName = name,
        durationMs = minutes * 60_000,
        sizeBytes = 1_000_000,
        width = 1920,
        height = 1080,
        dateModified = 0,
        folderName = "Movies",
    )

    @Test
    fun rendersPostersFromTheMediaFeed() = runComposeUiTest {
        val items = listOf(
            video(1, "Interstellar.mkv", 169),
            video(2, "Arrival.mp4", 116),
            video(3, "Dune.Part.Two.mkv", 166),
        )

        setContent {
            MediaPosterWall(items = items, onOpen = {})
        }

        // The processor runs its own actor loop, so poll rather than assume one frame is enough.
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText("Interstellar").fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithText("Interstellar").assertIsDisplayed()
        onNodeWithText("Arrival").assertIsDisplayed()
        onNodeWithText("Dune.Part.Two").assertIsDisplayed()
        // Duration badge comes from the data model, not the component definition.
        onNodeWithText("2:49:00").assertIsDisplayed()
    }

    @Test
    fun emptyFeedRendersNoPosters() = runComposeUiTest {
        setContent {
            MediaPosterWall(items = emptyList(), onOpen = {})
        }

        waitForIdle()

        onAllNodesWithText("Interstellar").assertCountEquals(0)
    }
}
