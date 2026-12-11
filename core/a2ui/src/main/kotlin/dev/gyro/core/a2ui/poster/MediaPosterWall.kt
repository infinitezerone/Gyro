package dev.gyro.core.a2ui.poster

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.model.processor.processInput
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.VideoMediaItem

/**
 * Renders a media feed as an A2UI poster wall.
 *
 * The wall is *produced* locally: this composable plays the agent's part, emitting the same
 * messages a remote agent would (`createSurface` / `updateDataModel` / `updateComponents`), and
 * the renderer is the stock `A2uiSurface`. Swapping the local producer for a real agent later
 * means replacing [PosterWallComposer] with a socket, not touching the rendering side.
 *
 * [layout] is the persisted wall configuration. It is deliberately a plain data class rather than
 * a message list: configuration has to survive process death and be editable by hand, while A2UI
 * messages carry a surface lifecycle and are recompiled on every render.
 */
@Composable
fun MediaPosterWall(
    items: List<VideoMediaItem>,
    onOpen: (VideoMediaItem) -> Unit,
    modifier: Modifier = Modifier,
    onLoadMore: () -> Unit = {},
    artwork: @Composable (url: String, modifier: Modifier) -> Unit = { _, _ -> },
    layout: PosterWallLayout = PosterWallLayout.Default,
    selection: BlockSelection = BlockSelection(),
    surfaceId: String = DEFAULT_SURFACE_ID,
) {
    val processor = remember {
        A2uiMessageProcessor(catalogs = listOf(gyroPosterWallCatalog()))
    }
    val parser = remember { A2uiMessageParser() }
    val surfaces by processor.activeSurfaces.collectAsState()

    LaunchedEffect(processor) { processor.collectMessages() }

    // 单栏和多栏的根组件类型不同，而 `updateComponents` 只能更新同 id 的组件，换不了类型。
    // 所以 surface id 带上形态：形态一变就换一个新 surface，旧的自然不被渲染。
    val activeSurfaceId = remember(layout, items, surfaceId) {
        val shape = if (PosterWallComposer.isStacked(layout, items)) "stack" else "grid"
        "$surfaceId:$shape"
    }
    val createdIds = remember { mutableSetOf<String>() }

    LaunchedEffect(items, layout, activeSurfaceId) {
        // `createSurface` for an id that already exists is a protocol error, so it is sent once
        // per surface and later emissions only update it.
        if (createdIds.add(activeSurfaceId)) {
            processor.processInput(parser, PosterWallComposer.createSurface(activeSurfaceId))
        }
        PosterWallComposer.messages(layout, items, activeSurfaceId).forEach { message ->
            processor.processInput(parser, message)
        }
    }

    val byId = remember(items) { items.associateBy { it.id.toString() } }

    CompositionLocalProvider(
        LocalPosterClick provides { mediaId -> byId[mediaId]?.let(onOpen) },
        LocalPosterWallLoadMore provides onLoadMore,
        LocalPosterArtwork provides artwork,
        LocalBlockSelection provides selection,
    ) {
        surfaces.firstOrNull { it.id == activeSurfaceId }?.let { surface ->
            A2uiSurface(surfaceModel = surface, modifier = modifier)
        }
    }
}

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

internal const val DEFAULT_SURFACE_ID = "gyro:poster-wall"
