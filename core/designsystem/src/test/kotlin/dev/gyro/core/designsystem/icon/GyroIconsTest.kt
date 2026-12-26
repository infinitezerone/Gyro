package dev.gyro.core.designsystem.icon

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.min

class GyroIconsTest {

    private val expectedDirectionalIcons = setOf(
        "ic_back",
        "ic_chevron_right",
        "ic_sort",
        "ic_playlist_play",
        "ic_playlist_play_outline",
        "ic_repeat",
        "ic_repeat_one",
        "ic_volume_high",
        "ic_volume_low",
        "ic_volume_mute",
        "ic_help",
        "ic_drive_file_move",
    )

    private fun resolveDrawableDir(): File =
        listOf(
            File("src/main/res/drawable"),
            File("core/designsystem/src/main/res/drawable"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate core/designsystem/src/main/res/drawable from ${File(".").absolutePath}")

    private fun listIconXmlFiles(): List<File> =
        resolveDrawableDir()
            .listFiles { file -> file.isFile && file.name.startsWith("ic_") && file.extension == "xml" }
            ?.sortedBy { it.name }
            .orEmpty()

    private fun parseXml(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    @Test
    fun iconSetMatchesDrawableXmlFiles() {
        assertEquals(86, GyroIcons.allDrawableNames.size)
        assertEquals(
            "图标资源名必须唯一",
            GyroIcons.allDrawableNames.size,
            GyroIcons.allDrawableNames.distinct().size,
        )
        assertEquals(86, GyroIcons.allDrawableIds.size)
        assertEquals(
            "图标资源 ID 必须唯一",
            GyroIcons.allDrawableIds.size,
            GyroIcons.allDrawableIds.distinct().size,
        )

        val diskNames = listIconXmlFiles().map { it.nameWithoutExtension }.toSet()
        assertEquals(
            "磁盘 drawable XML 清单与 GyroIcons 注册表必须一一对应",
            GyroIcons.allDrawableNames.toSet(),
            diskNames,
        )
    }

    @Test
    fun allXmlDrawablesFollowMaterialSymbolsContract() {
        val files = listIconXmlFiles()
        assertEquals(86, files.size)

        files.forEach { file ->
            val raw = file.readText()
            assertFalse("${file.name} 不应引用 ?attr/", raw.contains("?attr/"))
            assertFalse("${file.name} 不应引用 @android:", raw.contains("@android:"))
            assertFalse("${file.name} 不应引用 @color/", raw.contains("@color/"))

            val root = parseXml(file)
            assertEquals("${file.name} root tag", "vector", root.tagName)
            assertEquals("${file.name} width", "24dp", root.getAttributeNS(ANDROID_NS, "width"))
            assertEquals("${file.name} height", "24dp", root.getAttributeNS(ANDROID_NS, "height"))
            assertEquals("${file.name} viewportWidth", "960", root.getAttributeNS(ANDROID_NS, "viewportWidth"))
            assertEquals("${file.name} viewportHeight", "960", root.getAttributeNS(ANDROID_NS, "viewportHeight"))
            assertEquals("${file.name} 不应设置 android:tint", "", root.getAttributeNS(ANDROID_NS, "tint"))

            val pathElements = (0 until root.childNodes.length)
                .map { root.childNodes.item(it) }
                .filterIsInstance<Element>()
                .filter { it.tagName == "path" }
            assertTrue("${file.name} 至少包含一条 <path>", pathElements.isNotEmpty())

            pathElements.forEach { pathEl ->
                assertEquals(
                    "${file.name} fillColor",
                    "#FFFFFFFF",
                    pathEl.getAttributeNS(ANDROID_NS, "fillColor"),
                )
                assertTrue(
                    "${file.name} pathData 不能为空",
                    pathEl.getAttributeNS(ANDROID_NS, "pathData").isNotBlank(),
                )
            }
        }
    }

    private data class PathBounds(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
    )

    private class PathCursor(private val fileName: String) {
        var cx = 0f
        var cy = 0f
        var sx = 0f
        var sy = 0f
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        fun step(node: PathNode) {
            when (node) {
                is PathNode.MoveTo -> moveTo(node.x, node.y)
                is PathNode.RelativeMoveTo -> moveTo(cx + node.dx, cy + node.dy)
                is PathNode.LineTo -> set(node.x, node.y)
                is PathNode.RelativeLineTo -> set(cx + node.dx, cy + node.dy)
                is PathNode.HorizontalTo -> set(node.x, cy)
                is PathNode.RelativeHorizontalTo -> set(cx + node.dx, cy)
                is PathNode.VerticalTo -> set(cx, node.y)
                is PathNode.RelativeVerticalTo -> set(cx, cy + node.dy)
                is PathNode.Close -> set(sx, sy)
                else -> stepCurveOrArc(node)
            }
            assertTrue("$fileName 存在非有限坐标 ($cx, $cy)", cx.isFinite() && cy.isFinite())
            minX = min(minX, cx)
            minY = min(minY, cy)
            maxX = max(maxX, cx)
            maxY = max(maxY, cy)
        }

        private fun stepCurveOrArc(node: PathNode) {
            when (node) {
                is PathNode.QuadTo -> set(node.x2, node.y2)
                is PathNode.RelativeQuadTo -> set(cx + node.dx2, cy + node.dy2)
                is PathNode.ReflectiveQuadTo -> set(node.x, node.y)
                is PathNode.RelativeReflectiveQuadTo -> set(cx + node.dx, cy + node.dy)
                is PathNode.CurveTo -> set(node.x3, node.y3)
                is PathNode.RelativeCurveTo -> set(cx + node.dx3, cy + node.dy3)
                is PathNode.ReflectiveCurveTo -> set(node.x2, node.y2)
                is PathNode.RelativeReflectiveCurveTo -> set(cx + node.dx2, cy + node.dy2)
                is PathNode.ArcTo -> set(node.arcStartX, node.arcStartY)
                is PathNode.RelativeArcTo -> set(cx + node.arcStartDx, cy + node.arcStartDy)
                else -> Unit
            }
        }

        fun toBounds(): PathBounds = PathBounds(minX, minY, maxX, maxY)

        private fun moveTo(x: Float, y: Float) {
            cx = x
            cy = y
            sx = x
            sy = y
        }

        private fun set(x: Float, y: Float) {
            cx = x
            cy = y
        }
    }

    private fun measureIconBounds(file: File, parser: PathParser): PathBounds {
        val root = parseXml(file)
        val pathNodesList = (0 until root.childNodes.length)
            .map { root.childNodes.item(it) }
            .filterIsInstance<Element>()
            .filter { it.tagName == "path" }
            .map { pathEl -> parser.pathStringToNodes(pathEl.getAttributeNS(ANDROID_NS, "pathData")) }

        val cursor = PathCursor(file.name)
        pathNodesList.forEach { nodes ->
            assertTrue("${file.name} pathNodes 不能为空", nodes.isNotEmpty())
            nodes.forEach(cursor::step)
        }
        return cursor.toBounds()
    }

    @Test
    fun everyIconPathFitsInside960Viewport() {
        val parser = PathParser()
        listIconXmlFiles().forEach { file ->
            val bounds = measureIconBounds(file, parser)
            assertTrue("${file.name} minX=${bounds.minX} < 0", bounds.minX >= 0f)
            assertTrue("${file.name} maxX=${bounds.maxX} > 960", bounds.maxX <= 960f)
            assertTrue("${file.name} minY=${bounds.minY} < 0", bounds.minY >= 0f)
            assertTrue("${file.name} maxY=${bounds.maxY} > 960", bounds.maxY <= 960f)

            val span = max(bounds.maxX - bounds.minX, bounds.maxY - bounds.minY)
            assertTrue("${file.name} 尺寸过小 span=$span，疑为非 960 坐标系", span >= 200f)
        }
    }

    @Test
    fun directionalIconsEnableAutoMirrored() {
        listIconXmlFiles().forEach { file ->
            val baseName = file.nameWithoutExtension
            val root = parseXml(file)
            val autoMirrored = root.getAttributeNS(ANDROID_NS, "autoMirrored")
            if (baseName in expectedDirectionalIcons) {
                assertEquals("${file.name} 方向性图标应开启 autoMirrored", "true", autoMirrored)
            } else {
                assertEquals("${file.name} 非方向性图标不应开启 autoMirrored", "", autoMirrored)
            }
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
