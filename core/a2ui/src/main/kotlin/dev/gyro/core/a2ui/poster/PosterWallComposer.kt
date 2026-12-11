package dev.gyro.core.a2ui.poster

import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.WallGrouping
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 把一个 [PosterWallLayout] 和一批媒体条目编译成 A2UI 消息。
 *
 * 这是"配置 → 指令"的那一层，也是整个版式体系里唯一的纯函数：同样的输入永远产出同样的消息，
 * 所以它可以被单测覆盖，而渲染侧不需要知道版式是怎么来的。
 *
 * 两种产物结构：
 * - 单区块且无标题 → 根组件直接是 `PosterWall`（惰性网格），保留回收与分页；
 * - 多区块或有标题 → 根组件是 `WallStack`（可滚动），每栏一个 `SectionHeader` + 一个静态网格。
 *
 * 为什么要分两种：`LazyVerticalGrid` 不能嵌在 `Column` 里（高度无界会直接抛异常），
 * 而多栏必须有个纵向容器。所以多栏模式下每栏退化成静态网格 —— 单栏的条目量可能上万，
 * 多栏通常带 `limit`，这个取舍是划算的。
 */
object PosterWallComposer {

    /** 一次渲染要发给 `A2uiMessageProcessor` 的消息，顺序即发送顺序。 */
    fun messages(
        layout: PosterWallLayout,
        items: List<VideoMediaItem>,
        surfaceId: String,
    ): List<String> {
        val normalized = layout.normalized()
        val sections = expand(normalized, items)
        return listOf(
            // 数据先于组件：组件引用不存在的路径时渲染器会进错误态，反过来不会。
            dataModel(surfaceId, sections),
            components(surfaceId, normalized.columns, sections),
        )
    }

    /** 建 surface 的消息。同一个 id 重复创建是协议错误，所以调用方只发一次。 */
    fun createSurface(surfaceId: String): String = buildJsonObject {
        put("version", PROTOCOL_VERSION)
        putJsonObject("createSurface") {
            put("surfaceId", surfaceId)
            put("catalogId", POSTER_WALL_CATALOG_ID)
        }
    }.toString()

    /**
     * 展开分组：`ByFolder` 会按目录裂成多栏，其余保持一栏。
     *
     * 展开后的 id 由区块 id + 下标组成，保证稳定 —— 将来"只重生成这一栏"要靠它定位。
     * 目录按名称排序，避免每次渲染顺序抖动。
     */
    fun expand(layout: PosterWallLayout, items: List<VideoMediaItem>): List<RenderedSection> =
        layout.sections.withIndex().flatMap { (sectionIndex, section) ->
            val buckets: List<Pair<String?, List<VideoMediaItem>>> = when (section.grouping) {
                WallGrouping.All -> listOf(section.title to items)

                WallGrouping.ByFolder -> items
                    .groupBy { it.folderId }
                    .toSortedMap()
                    .map { (_, bucket) ->
                        // 同一目录下的条目 folderName 必然相同，取第一条即可。
                        val name = bucket.firstOrNull()?.folderName?.takeIf { it.isNotBlank() }
                        (name ?: section.title) to bucket
                    }
            }

            buckets.mapIndexed { index, (title, bucket) ->
                RenderedSection(
                    id = if (buckets.size == 1) section.id else "${section.id}#$index",
                    // 渲染下标 ≠ 规格下标：一个 `ByFolder` 区块会裂成多栏，它们共用一个配置。
                    sectionIndex = sectionIndex,
                    title = title,
                    showDuration = section.showDuration,
                    items = bucket
                        .sortedWith(section.sort.comparator())
                        .let { sorted -> section.limit?.let(sorted::take) ?: sorted },
                )
            }
        }

    /**
     * 把渲染出来的第 N 栏映射回它所属的规格区块。
     *
     * 面板编辑的是规格区块，而用户点的是渲染出来的栏；`ByFolder` 下两者数量不同，
     * 直接拿渲染下标去改 `layout.sections` 会改错或静默无效。
     */
    fun sectionIndexOf(
        layout: PosterWallLayout,
        items: List<VideoMediaItem>,
        renderedIndex: Int,
    ): Int? = expand(layout.normalized(), items).getOrNull(renderedIndex)?.sectionIndex

    /**
     * 这次渲染是不是"多栏结构"。
     *
     * 单栏无标题时根组件是 `PosterWall`，否则是 `WallStack` —— 两者类型不同，不能共用同一个
     * surface：`updateComponents` 只会更新同 id 的组件，不会把 `PosterWall` 换成 `WallStack`。
     * 所以宿主拿它拼 surface id，形态一变就换一个 surface。
     */
    fun isStacked(layout: PosterWallLayout, items: List<VideoMediaItem>): Boolean =
        expand(layout.normalized(), items).let { it.size != 1 || it.single().title != null }

    private fun dataModel(surfaceId: String, sections: List<RenderedSection>): String =
        buildJsonObject {
            put("version", PROTOCOL_VERSION)
            putJsonObject("updateDataModel") {
                put("surfaceId", surfaceId)
                putJsonObject("value") {
                    putJsonArray("sections") {
                        sections.forEach { addPosterArray(it.items) }
                    }
                }
            }
        }.toString()

    private fun components(
        surfaceId: String,
        columns: Int,
        sections: List<RenderedSection>,
    ): String = buildJsonObject {
        put("version", PROTOCOL_VERSION)
        putJsonObject("updateComponents") {
            put("surfaceId", surfaceId)
            putJsonArray("components") {
                val single = sections.size == 1 && sections.single().title == null
                if (single) {
                    addJsonObject {
                        put("id", ROOT_ID)
                        put("component", "PosterWall")
                        put("columns", columns)
                        putJsonObject("children") {
                            put("componentId", templateId(0))
                            put("path", "/sections/0")
                        }
                    }
                } else {
                    addJsonObject {
                        put("id", ROOT_ID)
                        put("component", "WallStack")
                        put("spacing", SECTION_SPACING_DP)
                        putJsonArray("children") {
                            sections.forEachIndexed { index, section ->
                                if (section.title != null) add(JsonPrimitive(headerId(index)))
                                add(JsonPrimitive(wallId(index)))
                            }
                        }
                    }
                    sections.forEachIndexed { index, section ->
                        if (section.title != null) {
                            addJsonObject {
                                put("id", headerId(index))
                                put("component", "SectionHeader")
                                put("title", section.title)
                            }
                        }
                        addJsonObject {
                            put("id", wallId(index))
                            put("component", "PosterWall")
                            put("columns", columns)
                            // 多栏模式下网格不自滚：外层 WallStack 负责滚动。
                            put("scrollable", false)
                            putJsonObject("children") {
                                put("componentId", templateId(index))
                                put("path", "/sections/$index")
                            }
                        }
                    }
                }

                sections.forEachIndexed { index, section ->
                    addJsonObject {
                        put("id", templateId(index))
                        put("component", "MediaPoster")
                        put("mediaId", binding("id"))
                        put("title", binding("title"))
                        put("artwork", binding("artwork"))
                        // 角标是区块级配置，而模板按栏独立生成，所以这里能逐栏开关。
                        if (section.showDuration) put("duration", binding("duration"))
                    }
                }
            }
        }
    }.toString()

    private fun JsonArrayBuilder.addPosterArray(items: List<VideoMediaItem>) {
        addJsonArray {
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

    private fun binding(path: String): JsonObject = buildJsonObject { put("path", path) }

    private fun headerId(index: Int) = "s$index-header"
    private fun wallId(index: Int) = "s$index-wall"
    private fun templateId(index: Int) = "s$index-poster"

    private const val PROTOCOL_VERSION = "v0.9.1"
    private const val ROOT_ID = "root"
    private const val SECTION_SPACING_DP = 18
}

/** 分组展开后的一栏，标题、角标配置与条目都已就位，可以直接编译。 */
data class RenderedSection(
    val id: String,
    /** 这一栏来自规格里的第几个区块。`ByFolder` 下多栏会共享同一个值。 */
    val sectionIndex: Int,
    val title: String?,
    val showDuration: Boolean,
    val items: List<VideoMediaItem>,
)
