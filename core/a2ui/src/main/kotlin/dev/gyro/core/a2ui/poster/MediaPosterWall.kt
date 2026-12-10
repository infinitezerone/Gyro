package dev.gyro.core.a2ui.poster

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.model.processor.processInput
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import dev.gyro.core.model.VideoMediaItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Renders a media feed as an A2UI poster wall.
 *
 * The wall is *produced* locally: this composable plays the agent's part, emitting the same
 * messages a remote agent would (`createSurface` / `updateDataModel` / `updateComponents`), and
 * the renderer is the stock `A2uiSurface`. Swapping the local producer for a real agent later
 * means replacing [posterWallMessages] with a socket, not touching the rendering side.
 */
@Composable
fun MediaPosterWall(
    items: List<VideoMediaItem>,
    onOpen: (VideoMediaItem) -> Unit,
    modifier: Modifier = Modifier,
    onLoadMore: () -> Unit = {},
    artwork: @Composable (url: String, modifier: Modifier) -> Unit = { _, _ -> },
    columns: Int = 3,
    surfaceId: String = DEFAULT_SURFACE_ID,
) {
    val processor = remember {
        A2uiMessageProcessor(catalogs = listOf(gyroPosterWallCatalog()))
    }
    val parser = remember { A2uiMessageParser() }
    val surfaces by processor.activeSurfaces.collectAsState()

    LaunchedEffect(processor) { processor.collectMessages() }

    var created by remember { mutableStateOf(false) }
    LaunchedEffect(items, columns, surfaceId) {
        val (dataModel, components) = posterWallMessages(surfaceId, items, columns)
        // `createSurface` for an id that already exists is a protocol error, so it is sent once
        // per surface and later emissions only update it.
        if (!created) {
            processor.processInput(parser, createSurface(surfaceId))
            created = true
        }
        processor.processInput(parser, dataModel)
        processor.processInput(parser, components)
    }

    val byId = remember(items) { items.associateBy { it.id.toString() } }

    CompositionLocalProvider(
        LocalPosterClick provides { mediaId -> byId[mediaId]?.let(onOpen) },
        LocalPosterWallLoadMore provides onLoadMore,
        LocalPosterArtwork provides artwork,
    ) {
        surfaces.firstOrNull()?.let { surface ->
            A2uiSurface(surfaceModel = surface, modifier = modifier)
        }
    }
}

private fun createSurface(surfaceId: String): String = buildJsonObject {
    put("version", PROTOCOL_VERSION)
    putJsonObject("createSurface") {
        put("surfaceId", surfaceId)
        put("catalogId", POSTER_WALL_CATALOG_ID)
    }
}.toString()

/**
 * One data-model write plus one component tree. The posters are a `ChildList` template over
 * `/items`, so the item count lives in the data model and the component list stays constant.
 */
private fun posterWallMessages(
    surfaceId: String,
    items: List<VideoMediaItem>,
    columns: Int,
): Pair<String, String> {
    val dataModel = buildJsonObject {
        put("version", PROTOCOL_VERSION)
        putJsonObject("updateDataModel") {
            put("surfaceId", surfaceId)
            putJsonObject("value") {
                putJsonArray("items") {
                    items.forEach { item ->
                        addJsonObject {
                            put("id", item.id.toString())
                            put("title", item.displayName.substringBeforeLast('.'))
                            put("artwork", item.thumbnailUrl ?: item.uriString)
                            put("duration", formatDuration(item.durationMs))
                        }
                    }
                }
            }
        }
    }

    val components = buildJsonObject {
        put("version", PROTOCOL_VERSION)
        putJsonObject("updateComponents") {
            put("surfaceId", surfaceId)
            putJsonArray("components") {
                addJsonObject {
                    put("id", ROOT_ID)
                    put("component", "PosterWall")
                    put("columns", columns)
                    putJsonObject("children") {
                        put("componentId", POSTER_TEMPLATE_ID)
                        put("path", "/items")
                    }
                }
                addJsonObject {
                    put("id", POSTER_TEMPLATE_ID)
                    put("component", "MediaPoster")
                    put("mediaId", binding("id"))
                    put("title", binding("title"))
                    put("artwork", binding("artwork"))
                    put("duration", binding("duration"))
                }
            }
        }
    }

    return dataModel.toString() to components.toString()
}

private fun binding(path: String): JsonObject = buildJsonObject { put("path", path) }

/** mm:ss below an hour, h:mm:ss above; the poster badge has no room for milliseconds. */
internal fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1_000).coerceAtLeast(0)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

private const val PROTOCOL_VERSION = "v0.9.1"
private const val DEFAULT_SURFACE_ID = "gyro:poster-wall"
private const val ROOT_ID = "root"
private const val POSTER_TEMPLATE_ID = "poster"
