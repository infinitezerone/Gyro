package dev.gyro.core.a2ui.poster

import androidx.a2ui.compose.runtime.A2uiComponentProperties
import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.runtime.A2uiComponentState
import androidx.a2ui.compose.runtime.A2uiProperty
import androidx.a2ui.compose.runtime.observeA2uiComponentState
import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.compose.ui.A2uiComponent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Catalog the poster wall is rendered from; the agent side sees exactly this contract. */
const val POSTER_WALL_CATALOG_ID = "https://gyro.dev/catalogs/media/poster-wall/v1/catalog.json"

/**
 * A poster tap is a UI concern, not an agent action: the wall is generated locally from the
 * media feed, so routing the click through [A2uiComponentScope.dispatchAction] would only add
 * a round trip through the outbound event stream. When an agent starts driving the layout the
 * action route becomes the right one; until then this keeps the wall synchronous.
 */
val LocalPosterClick = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Fired when the wall scrolls near its end, so the host can append the next page. */
val LocalPosterWallLoadMore = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Artwork renderer supplied by the host. `:core:a2ui` may not reach `:core:data`, which owns the
 * throttled hardware-thumbnail pipeline, so the app injects its own loader here — the same
 * division the official Basic Catalog uses for its image/video/audio renderers.
 */
val LocalPosterArtwork = staticCompositionLocalOf<@Composable (url: String, modifier: Modifier) -> Unit> {
    { _, modifier ->
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
    }
}

/** The components the poster wall may use. Both are declared, so an agent can only emit these. */
fun gyroPosterWallCatalog(): A2uiCatalog = A2uiCatalog(
    catalogId = POSTER_WALL_CATALOG_ID,
    components = listOf(PosterWallComponent, MediaPosterComponent),
)

/**
 * Grid container. Children arrive as a `ChildList`, which covers both a static id array and a
 * data-model template, so the producer can stream one component and let the data model decide
 * how many posters exist.
 */
object PosterWallComponent : A2uiComponent {

    private val childrenProp = A2uiProperty.childList("children", required = true)
    private val columnsProp = A2uiProperty.number("columns", 3)

    override val name = "PosterWall"
    override val description = "A grid of media posters."
    override val properties = listOf(childrenProp, columnsProp)

    @Composable
    override fun A2uiComponentScope.Content(
        properties: A2uiComponentProperties,
        modifier: Modifier,
    ) {
        val children = properties.bindChildReferences(childrenProp) ?: return
        val columns = properties[columnsProp]?.toInt()?.coerceIn(1, 8) ?: 3
        val gridState = rememberLazyGridState()
        val loadMore = LocalPosterWallLoadMore.current

        LaunchedEffect(gridState, loadMore) {
            snapshotFlow {
                val info = gridState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= info.totalItemsCount - 4
            }.distinctUntilChanged().collect { atEnd -> if (atEnd) loadMore() }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(children, key = { it.id + it.baseDataPath.orEmpty() }) { reference ->
                when (val state = observeA2uiComponentState(reference)) {
                    is A2uiComponentState.Success -> A2uiComponent(state.component)
                    is A2uiComponentState.Error -> PosterPlaceholder()
                    A2uiComponentState.Loading -> PosterPlaceholder()
                }
            }
        }
    }
}

/** One poster: artwork, title and duration. */
object MediaPosterComponent : A2uiComponent {

    private val titleProp = A2uiProperty.dynamicString("title", required = true)
    private val artworkProp = A2uiProperty.dynamicString("artwork")
    private val durationProp = A2uiProperty.dynamicString("duration")
    // Bound rather than static: inside a ChildList template every poster shares this component
    // definition, so the media id can only come from the data model item.
    private val mediaIdProp = A2uiProperty.dynamicString("mediaId", required = true)

    override val name = "MediaPoster"
    override val description = "A single media poster with artwork, title and duration."
    override val properties = listOf(mediaIdProp, titleProp, artworkProp, durationProp)

    @Composable
    override fun A2uiComponentScope.Content(
        properties: A2uiComponentProperties,
        modifier: Modifier,
    ) {
        val mediaId = properties.bind(mediaIdProp)
        val title = properties.bind(titleProp) ?: return
        val artwork = properties.bind(artworkProp)
        val duration = properties.bind(durationProp)
        val onClick = LocalPosterClick.current

        // Only the artwork is clipped: a rounded clip on the whole column eats the first
        // glyph of the title, which sits in the bottom corner.
        Column(
            modifier = modifier.clickable(enabled = mediaId != null) { mediaId?.let(onClick) },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (artwork != null) {
                    LocalPosterArtwork.current(artwork, Modifier.fillMaxSize())
                }
                if (duration != null) {
                    Text(
                        text = duration,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun PosterPlaceholder() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    )
}
