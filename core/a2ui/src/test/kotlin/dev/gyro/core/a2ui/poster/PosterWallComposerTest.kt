package dev.gyro.core.a2ui.poster

import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.WallGrouping
import dev.gyro.core.model.WallSection
import dev.gyro.core.model.WallSort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版式编译器的行为契约。
 *
 * 这一层是纯函数，所以这些用例不需要设备、不需要渲染器，也不依赖 A2UI 的 alpha API ——
 * 它们断言的是"配置如何变成消息"，也就是将来 AI 生成版式时唯一需要保证的东西。
 */
class PosterWallComposerTest {

    @Test
    fun `single untitled section renders a bare lazy grid`() {
        val components = components(PosterWallLayout(), listOf(item(1, "a.mkv")))

        val root = components.first()
        assertEquals("root", root.string("id"))
        assertEquals("PosterWall", root.string("component"))
        assertEquals(
            "/sections/0",
            root["children"]!!.jsonObject.string("path"),
        )
        assertNull("多栏容器不该出现在单栏布局里", root["scrollable"])
    }

    @Test
    fun `multiple sections stack and emit one header each`() {
        val layout = PosterWallLayout(
            columns = 4,
            sections = listOf(
                WallSection(id = "recent", title = "最近添加"),
                WallSection(id = "all", title = "全部"),
            ),
        )

        val components = components(layout, listOf(item(1, "a.mkv")))
        val root = components.first()

        assertEquals("WallStack", root.string("component"))
        assertEquals(
            listOf("s0-header", "s0-wall", "s1-header", "s1-wall"),
            root["children"]!!.jsonArray.map { it.jsonPrimitive.content },
        )

        val header = components.first { it.string("id") == "s0-header" }
        assertEquals("SectionHeader", header.string("component"))
        assertEquals("最近添加", header.string("title"))

        // 多栏模式下网格不能自滚，否则嵌在 Column 里会因为高度无界崩掉。
        val wall = components.first { it.string("id") == "s0-wall" }
        assertEquals("false", wall.string("scrollable"))
        assertEquals("4", wall.string("columns"))
    }

    @Test
    fun `grouping by folder splits into one section per folder in name order`() {
        val layout = PosterWallLayout(
            sections = listOf(WallSection(title = null, grouping = WallGrouping.ByFolder)),
        )
        val items = listOf(
            item(1, "b1.mkv", folder = "Zeta"),
            item(2, "a1.mkv", folder = "Alpha"),
            item(3, "a2.mkv", folder = "Alpha"),
        )

        val sections = PosterWallComposer.expand(layout, items)

        assertEquals(listOf("Alpha", "Zeta"), sections.map { it.title })
        // 默认排序是修改时间倒序，dateModified 在用例里等于 id，所以 3 在 2 前面。
        assertEquals(listOf(3L, 2L), sections[0].items.map { it.id })
        assertEquals(listOf(1L), sections[1].items.map { it.id })
        // 裂开后 id 必须稳定且唯一，将来"只重生成这一栏"要靠它定位。
        assertEquals(listOf("default#0", "default#1"), sections.map { it.id })
    }

    @Test
    fun `limit applies after sorting not before`() {
        val layout = PosterWallLayout(
            sections = listOf(WallSection(sort = WallSort.DurationDesc, limit = 2)),
        )
        val items = listOf(
            item(1, "short.mkv", duration = 10_000),
            item(2, "long.mkv", duration = 90_000),
            item(3, "mid.mkv", duration = 50_000),
        )

        val sections = PosterWallComposer.expand(layout, items)

        assertEquals(listOf(2L, 3L), sections.single().items.map { it.id })
    }

    @Test
    fun `name sort is case insensitive`() {
        val layout = PosterWallLayout(sections = listOf(WallSection(sort = WallSort.NameAsc)))
        val items = listOf(
            item(1, "b.mkv"),
            item(2, "A.mkv"),
            item(3, "c.mkv"),
        )

        val sections = PosterWallComposer.expand(layout, items)

        assertEquals(listOf(2L, 1L, 3L), sections.single().items.map { it.id })
    }

    @Test
    fun `columns and section count are clamped before compiling`() {
        val layout = PosterWallLayout(
            columns = 99,
            sections = (1..20).map { WallSection(id = "s$it", title = "S$it") },
        )

        val components = components(layout, listOf(item(1, "a.mkv")))

        assertEquals(
            PosterWallLayout.MAX_COLUMNS.toString(),
            components.first { it.string("id") == "s0-wall" }.string("columns"),
        )
        assertEquals(
            PosterWallLayout.MAX_SECTIONS,
            components.count { it.string("component") == "SectionHeader" },
        )
    }

    @Test
    fun `duration binding disappears when the section hides it`() {
        val layout = PosterWallLayout(
            sections = listOf(WallSection(title = "无角标", showDuration = false)),
        )

        val components = components(layout, listOf(item(1, "a.mkv")))

        val template = components.first { it.string("component") == "MediaPoster" }
        assertNull(template["duration"])
        assertTrue(template.containsKey("title"))
    }

    @Test
    fun `data model carries one array per rendered section`() {
        val layout = PosterWallLayout(
            sections = listOf(
                WallSection(id = "a", title = "A"),
                WallSection(id = "b", title = "B"),
            ),
        )

        val data = dataModel(layout, listOf(item(1, "a.mkv")))

        val sections = data["value"]!!.jsonObject["sections"]!!.jsonArray
        assertEquals(2, sections.size)
        // 同一批条目被两个区块各用一次，是用户的选择，不是重复 bug。
        assertEquals(1, sections[0].jsonArray.size)
        assertEquals(1, sections[1].jsonArray.size)
    }

    @Test
    fun `rendered sections map back to the spec section that produced them`() {
        val layout = PosterWallLayout(
            sections = listOf(WallSection(grouping = WallGrouping.ByFolder)),
        )
        val items = listOf(
            item(1, "a.mkv", folder = "Zeta"),
            item(2, "b.mkv", folder = "Alpha"),
        )

        // 两栏都来自同一个规格区块：改分组/排序时它们必须一起变。
        assertEquals(0, PosterWallComposer.sectionIndexOf(layout, items, 0))
        assertEquals(0, PosterWallComposer.sectionIndexOf(layout, items, 1))
        assertNull(PosterWallComposer.sectionIndexOf(layout, items, 2))
    }

    @Test
    fun `rendered index skips ahead when the previous section expanded`() {
        val layout = PosterWallLayout(
            sections = listOf(
                WallSection(id = "folders", grouping = WallGrouping.ByFolder),
                WallSection(id = "rest", title = "全部"),
            ),
        )
        val items = listOf(
            item(1, "a.mkv", folder = "Zeta"),
            item(2, "b.mkv", folder = "Alpha"),
        )

        // 前两栏属于第一个区块，第三栏才轮到第二个。
        assertEquals(0, PosterWallComposer.sectionIndexOf(layout, items, 0))
        assertEquals(0, PosterWallComposer.sectionIndexOf(layout, items, 1))
        assertEquals(1, PosterWallComposer.sectionIndexOf(layout, items, 2))
    }

    private fun components(layout: PosterWallLayout, items: List<VideoMediaItem>): List<JsonObject> =
        PosterWallComposer.messages(layout, items, SURFACE_ID)[1]
            .let { Json.parseToJsonElement(it).jsonObject }
            .let { it["updateComponents"]!!.jsonObject }
            .let { it["components"]!!.jsonArray }
            .map { it.jsonObject }

    private fun dataModel(layout: PosterWallLayout, items: List<VideoMediaItem>): JsonObject =
        PosterWallComposer.messages(layout, items, SURFACE_ID)[0]
            .let { Json.parseToJsonElement(it).jsonObject }
            .let { it["updateDataModel"]!!.jsonObject }

    /** 只读标量字段；容器字段（children / sections）在用例里单独展开。 */
    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun item(
        id: Long,
        name: String,
        folder: String = "Anime",
        duration: Long = 60_000,
    ) = VideoMediaItem(
        id = id,
        uriString = "content://media/$id",
        displayName = name,
        durationMs = duration,
        sizeBytes = 0,
        width = 1920,
        height = 1080,
        dateModified = id,
        folderName = folder,
        folderKey = "/$folder",
    )

    private companion object {
        const val SURFACE_ID = "test:wall"
    }
}
