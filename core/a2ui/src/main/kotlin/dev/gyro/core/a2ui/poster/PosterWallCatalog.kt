package dev.gyro.core.a2ui.poster

import androidx.a2ui.compose.runtime.A2uiComponentProperties
import androidx.a2ui.compose.runtime.A2uiComponentReference
import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.runtime.A2uiComponentState
import androidx.a2ui.compose.runtime.A2uiProperty
import androidx.a2ui.compose.runtime.observeA2uiComponentState
import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.compose.ui.A2uiComponent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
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

/**
 * The components the poster wall may use. All four are declared, so an agent can only emit these.
 *
 * [WallStackComponent] and [SectionHeaderComponent] exist because a wall with more than one section
 * needs a container: a `ChildList` of posters alone can only describe a single grid, and the
 * section titles have nowhere to live. Both stay deliberately dumb — no styling knobs, no
 * interaction — so the whitelist does not quietly grow into a general-purpose UI toolkit.
 */
fun gyroPosterWallCatalog(): A2uiCatalog = A2uiCatalog(
    catalogId = POSTER_WALL_CATALOG_ID,
    components = listOf(
        WallStackComponent,
        SectionHeaderComponent,
        PosterWallComponent,
        MediaPosterComponent,
    ),
)

/**
 * 编辑态下"这一栏被选中"的契约。
 *
 * 渲染层只做两件事：给选中的区块画一圈虚线，以及把点击上报成区块 id。
 * 选中之后弹什么面板、改什么参数，全是宿主的决定 —— 这样 `:core:a2ui` 不需要知道
 * "版式编辑"这个概念存在，白名单组件也不会因为编辑功能而长出交互分支。
 */
data class BlockSelection(
    /** 当前选中的区块 id（`s{index}-wall`），null 表示没有选中。 */
    val selectedId: String? = null,
    /** 非编辑态时为 false，此时区块既不画边界也不吃点击，海报照常可点。 */
    val enabled: Boolean = false,
    val onSelect: (String) -> Unit = {},
)

val LocalBlockSelection = staticCompositionLocalOf { BlockSelection() }

/** 海报墙上的一个区块 id。宿主靠它把点击映射回 `PosterWallLayout.sections` 的下标。 */
fun wallBlockId(sectionIndex: Int): String = "s$sectionIndex-wall"

/**
 * 垂直容器 for sections. Order comes from the `children` list, spacing from the
 * producer, so the composer — not the agent — decides how the wall breathes.
 */
object WallStackComponent : A2uiComponent {

    private val childrenProp = A2uiProperty.childList("children", required = true)
    private val spacingProp = A2uiProperty.number("spacing", DEFAULT_SPACING_DP)

    override val name = "WallStack"
    override val description = "A vertical stack of wall sections."
    override val properties = listOf(childrenProp, spacingProp)

    @Composable
    override fun A2uiComponentScope.Content(
        properties: A2uiComponentProperties,
        modifier: Modifier,
    ) {
        val children = properties.bindChildReferences(childrenProp) ?: return
        val spacing = properties[spacingProp]?.toInt()?.coerceIn(0, 48) ?: DEFAULT_SPACING_DP
        val selection = LocalBlockSelection.current

        Column(
            modifier = modifier
                .fillMaxWidth()
                // 多栏模式下这里是唯一的滚动容器：每栏的网格都是静态的。
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.dp),
        ) {
            children.forEach { reference ->
                val isSelected = selection.enabled && selection.selectedId == reference.id
                Box(
                    modifier = Modifier
                        .then(if (isSelected) Modifier.selectedBlockOutline() else Modifier)
                        .then(
                            if (selection.enabled) {
                                Modifier.clickable(
                                    // 不要涟漪：编辑态下点区块是"选中"，不是"触发动作"。
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { selection.onSelect(reference.id) }
                            } else {
                                Modifier
                            }
                        ),
                ) {
                    when (val state = observeA2uiComponentState(reference)) {
                        is A2uiComponentState.Success -> A2uiComponent(state.component)
                        // A section that fails to resolve is one missing row, not a blank wall:
                        // the siblings keep rendering.
                        is A2uiComponentState.Error, A2uiComponentState.Loading -> Unit
                    }
                }
            }
        }
    }

    private const val DEFAULT_SPACING_DP = 18
}

/**
 * 选中边界：细虚线 + 6dp 内缩，让边界和海报之间留出呼吸。
 *
 * 画在 `drawBehind` 而不是用 `border`，因为 Compose 的 `border` 不支持虚线；
 * 内缩靠后面的 `padding` 实现，这样描边不会被内容压住。
 * 颜色在组合期读出来再交给绘制阶段，绘制阶段不碰主题。
 */
@Composable
private fun Modifier.selectedBlockOutline(): Modifier {
    val color = MaterialTheme.colorScheme.primary
    return this
        .drawBehind {
            val stroke = 1.5.dp.toPx()
            drawRoundRect(
                color = color,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(
                    width = stroke,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                    ),
                ),
            )
        }
        .padding(6.dp)
}

/** One section title. Static text only — a header is a label, not an interactive surface. */
object SectionHeaderComponent : A2uiComponent {

    private val titleProp = A2uiProperty.dynamicString("title", required = true)

    override val name = "SectionHeader"
    override val description = "A section title above a group of posters."
    override val properties = listOf(titleProp)

    @Composable
    override fun A2uiComponentScope.Content(
        properties: A2uiComponentProperties,
        modifier: Modifier,
    ) {
        val title = properties.bind(titleProp) ?: return
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier
                .fillMaxWidth()
                // 4dp keeps the glyph start aligned with the grid's first poster, which sits
                // inside the grid's own 12dp content padding.
                .padding(horizontal = 4.dp),
        )
    }
}

/**
 * Grid container. Children arrive as a `ChildList`, which covers both a static id array and a
 * data-model template, so the producer can stream one component and let the data model decide
 * how many posters exist.
 */
object PosterWallComponent : A2uiComponent {

    private val childrenProp = A2uiProperty.childList("children", required = true)
    private val columnsProp = A2uiProperty.number("columns", 3)
    private val scrollableProp = A2uiProperty.booleanWithDefault("scrollable", true)

    override val name = "PosterWall"
    override val description = "A grid of media posters."
    override val properties = listOf(childrenProp, columnsProp, scrollableProp)

    @Composable
    override fun A2uiComponentScope.Content(
        properties: A2uiComponentProperties,
        modifier: Modifier,
    ) {
        val children = properties.bindChildReferences(childrenProp) ?: return
        val columns = properties[columnsProp]?.toInt()?.coerceIn(1, 8) ?: 3
        // 多栏模式下网格嵌在 WallStack 里，高度无界，惰性网格会直接抛异常，
        // 所以那种情况退化成静态网格，由外层容器负责滚动。
        val scrollable = properties[scrollableProp] ?: true

        if (scrollable) {
            ScrollableGrid(children, columns, modifier)
        } else {
            StaticGrid(children, columns, modifier)
        }
    }
}

@Composable
private fun A2uiComponentScope.ScrollableGrid(
    children: List<A2uiComponentReference>,
    columns: Int,
    modifier: Modifier,
) {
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

/**
 * 不自滚的网格：按行切片，用等权重的空位把最后一行补齐，
 * 否则末行条目会按自身宽度铺开，列宽和上面几行对不齐。
 */
@Composable
private fun A2uiComponentScope.StaticGrid(
    children: List<A2uiComponentReference>,
    columns: Int,
    modifier: Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        children.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { reference ->
                    Box(Modifier.weight(1f)) {
                        when (val state = observeA2uiComponentState(reference)) {
                            is A2uiComponentState.Success -> A2uiComponent(state.component)
                            is A2uiComponentState.Error -> PosterPlaceholder()
                            A2uiComponentState.Loading -> PosterPlaceholder()
                        }
                    }
                }
                repeat(columns - row.size) {
                    Spacer(Modifier.weight(1f))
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
        // 编辑态下海报不是播放目标，而是"这一栏"的一部分：不吃点击，
        // 让事件冒泡到外层区块，由它把整栏选中。
        val blockSelection = LocalBlockSelection.current

        // Only the artwork is clipped: a rounded clip on the whole column eats the first
        // glyph of the title, which sits in the bottom corner.
        Column(
            modifier = modifier.clickable(
                enabled = !blockSelection.enabled && mediaId != null,
            ) { mediaId?.let(onClick) },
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
