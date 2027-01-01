package dev.gyro.feature.settings.folders

import dev.gyro.core.model.FolderId
import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenFolderLabelTest {

    @Test
    fun `a live folder shows the name the library uses`() {
        // Hidden records store only identity; the name is looked up from the library -- that is the wording the user saw on that card.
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
        // Document ids are opaque and cannot be restored to a path; at least it must not display as blank.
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
