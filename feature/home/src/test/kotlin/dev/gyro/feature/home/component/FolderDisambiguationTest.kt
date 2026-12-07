package dev.gyro.feature.home.component

import dev.gyro.core.model.FolderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 同名文件夹在按身份分组后仍会显示成两个一模一样的卡片，这里锁定区分规则：
 * 取**能区分开的最短父路径后缀**，只在真的重名时才出现。
 */
class FolderDisambiguationTest {

    private fun summary(id: String, name: String) = LocalFolderSummary(
        folderId = FolderId(id),
        folderName = name,
        videoCount = 1,
        totalSizeBytes = 1_000L,
        latestModified = 0L,
    )

    @Test
    fun `distinct names get no hint`() {
        val result = listOf(
            summary("ms:Movies/Show1/S1", "S1"),
            summary("ms:Movies/Show2/S2", "S2"),
        ).withFolderPathHints()

        assertEquals(listOf(null, null), result.map { it.folderPathHint })
    }

    @Test
    fun `sibling folders are told apart by their parent`() {
        val result = listOf(
            summary("ms:Movies/Show1/S1", "S1"),
            summary("ms:Movies/Show2/S1", "S1"),
        ).withFolderPathHints()

        assertEquals(listOf("Show1", "Show2"), result.map { it.folderPathHint })
    }

    @Test
    fun `identical parents widen the suffix until it is unique`() {
        // 父目录同名时只看一级还不够，必须继续往前扩，否则仍然两张一样的卡片。
        val result = listOf(
            summary("ms:Anime/A/Show/S1", "S1"),
            summary("ms:Anime/B/Show/S1", "S1"),
        ).withFolderPathHints()

        assertEquals(listOf("A/Show", "B/Show"), result.map { it.folderPathHint })
    }

    @Test
    fun `three way collision resolves every member`() {
        val result = listOf(
            summary("ms:X/A/Show/S1", "S1"),
            summary("ms:Y/A/Show/S1", "S1"),
            summary("ms:X/B/Show/S1", "S1"),
        ).withFolderPathHints()

        // 每个成员各自取最短的唯一后缀，不需要统一长度。
        assertEquals(
            listOf("X/A/Show", "Y/A/Show", "B/Show"),
            result.map { it.folderPathHint },
        )
    }

    @Test
    fun `an opaque saf id still yields a distinguishable hint`() {
        // document id 不透明，按官方口径不解析；用短哈希保证两个同名目录仍能分开。
        val result = listOf(
            summary("saf:primary%3AShowA%2FS1", "S1"),
            summary("saf:primary%3AShowB%2FS1", "S1"),
        ).withFolderPathHints()

        result.forEach { assertEquals("#", it.folderPathHint?.take(1)) }
        assertNotEquals(result[0].folderPathHint, result[1].folderPathHint)
    }

    @Test
    fun `legacy rows without a key stay untouched`() {
        val result = listOf(
            summary("legacy:S1", "S1"),
            summary("legacy:S1", "S1"),
        ).withFolderPathHints()

        assertNull(result[0].folderPathHint)
    }

    @Test
    fun `the card title carries the path only when names collide`() {
        val (first, second) = listOf(
            summary("ms:Movies/Show1/S1", "S1"),
            summary("ms:Movies/Show2/S1", "S1"),
        ).withFolderPathHints()

        // 路径在主标题里，副标题仍然只表达数量。
        assertEquals("Show1/S1", first.cardTitle("Unknown"))
        assertEquals("Show2/S1", second.cardTitle("Unknown"))
    }

    @Test
    fun `an unambiguous folder keeps its bare name`() {
        val only = listOf(summary("ms:Movies/S1", "S1")).withFolderPathHints().single()

        assertEquals("S1", only.cardTitle("Unknown"))
    }

    @Test
    fun `a blank name falls back to the unknown label`() {
        val blank = listOf(summary("ms:Movies/S1", " ")).withFolderPathHints().single()

        assertEquals("Unknown", blank.cardTitle("Unknown"))
    }

    @Test
    fun `folder identity becomes a readable title`() {
        // 导航参数装的是身份，直接显示会把 ms: 前缀和编码暴露给用户。
        assertEquals("Movies/Show1/S1", folderReadableLabel("ms:Movies/Show1/S1", "S1"))
        assertEquals("S1", folderReadableLabel("legacy:S1", "S1"))
        // SAF 的 document id 不可读，回落到目录名。
        assertEquals("S1", folderReadableLabel("saf:primary%3AShow%2FS1", "S1"))
        // 身份缺失时回落目录名；「全部视频」这个特例由调用方用 null 身份另行判断。
        assertEquals("S1", folderReadableLabel(null, "S1"))
        assertNull(folderReadableLabel(null, null))
    }

    @Test
    fun `hints are attached independently of ordering`() {
        val rows = listOf(
            summary("ms:Movies/Show2/S1", "S1"),
            summary("ms:Movies/Show1/S1", "S1"),
        )
        val result = rows.withFolderPathHints()

        assertEquals(listOf("Show2", "Show1"), result.map { it.folderPathHint })
    }
}
