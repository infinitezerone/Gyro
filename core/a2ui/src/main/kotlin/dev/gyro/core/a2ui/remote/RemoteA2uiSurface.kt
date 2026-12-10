package dev.gyro.core.a2ui.remote

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.model.processor.processInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.gyro.core.a2ui.poster.LocalPosterArtwork
import dev.gyro.core.a2ui.poster.LocalPosterClick
import dev.gyro.core.a2ui.poster.LocalPosterWallLoadMore
import dev.gyro.core.a2ui.poster.POSTER_WALL_CATALOG_ID
import dev.gyro.core.a2ui.poster.gyroPosterWallCatalog

/**
 * Renders a surface whose layout arrives over the network.
 *
 * Nothing about the layout is decided here: the endpoint chooses which components to use, how
 * many of them, and how they nest. This only wires the protocol, which is the difference from
 * [dev.gyro.core.a2ui.poster.MediaPosterWall], where the app produces its own messages.
 *
 * The injection points ([onPosterClick], [artwork]) stay local on purpose. Artwork loading and
 * navigation are host capabilities, not part of the wire format, so a remote agent can name a
 * poster but still cannot decide how a thumbnail is drawn.
 */
@Composable
fun RemoteA2uiSurface(
    endpoint: String,
    modifier: Modifier = Modifier,
    onLoadMore: () -> Unit = {},
    onPosterClick: (String) -> Unit = {},
    artwork: @Composable (url: String, modifier: Modifier) -> Unit = { _, _ -> },
) {
    val processor = remember { A2uiMessageProcessor(catalogs = listOf(gyroPosterWallCatalog())) }
    val parser = remember { A2uiMessageParser() }
    val surfaces by processor.activeSurfaces.collectAsState()
    var failure by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(processor) { processor.collectMessages() }

    LaunchedEffect(endpoint) {
        runCatching { A2uiRemoteFeed.fetch(endpoint, POSTER_WALL_CATALOG_ID) }
            .onSuccess { feed ->
                feed.messages.forEach { processor.processInput(parser, it) }
                // Unsupported messages are reported rather than thrown: a v1.0 agent may send
                // features this renderer has no equivalent for, and dropping one message should
                // not blank out a surface that is otherwise renderable.
                if (feed.messages.isEmpty()) {
                    failure = "agent sent no renderable messages"
                }
            }
            .onFailure { failure = it.message ?: it::class.simpleName }
    }

    val surface = surfaces.firstOrNull()
    CompositionLocalProvider(
        LocalPosterClick provides onPosterClick,
        LocalPosterWallLoadMore provides onLoadMore,
        LocalPosterArtwork provides artwork,
    ) {
        when {
            surface != null -> A2uiSurface(surfaceModel = surface, modifier = modifier.fillMaxSize())
            failure != null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("A2UI: $failure")
            }
            else -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}
