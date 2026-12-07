package dev.gyro.feature.settings.folders

import dev.gyro.core.model.FolderId
import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenFolderLabelTest {

    @Test
    fun `a live folder shows the name the library uses`() {
        // 隐藏记录只存身份，名字要从媒体库反查；这才是用户在那张卡片上见过的写法。
        assertEquals(
            "S1",
            hiddenFolderLabel(
                FolderId("ms:Movies/Show1/S1"),
                mapOf(FolderId("ms:Movies/Show1/S1") to "S1", FolderId("ms:Movies/Show2/S1") to "S1"),
            ),
        )
    }

    @Test
    fun `a removed folder falls back to its readable path`() {
        assertEquals("Movies/Show1/S1", hiddenFolderLabel(FolderId("ms:Movies/Show1/S1"), emptyMap()))
        assertEquals("Old", hiddenFolderLabel(FolderId("legacy:Old"), emptyMap()))
    }

    @Test
    fun `an opaque saf id is shown as is`() {
        // document id 不透明，没法还原成路径；至少不能显示成空白。
        val id = FolderId("saf:primary%3AShow%2FS1")
        assertEquals(id.value, hiddenFolderLabel(id, emptyMap()))
    }

    @Test
    fun `a blank name does not shadow the fallback`() {
        assertEquals(
            "Movies/Show1/S1",
            hiddenFolderLabel(FolderId("ms:Movies/Show1/S1"), mapOf(FolderId("ms:Movies/Show1/S1") to " ")),
        )
    }
}
