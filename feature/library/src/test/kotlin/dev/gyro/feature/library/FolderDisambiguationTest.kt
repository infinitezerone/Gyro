package dev.gyro.feature.library

import dev.gyro.core.model.FolderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Same-named folders would still render as two identical cards after grouping by identity; this locks down the rule:
 * use the **shortest distinguishing parent-path suffix**, only on real name collisions.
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
        // When the parent directory names match, one level is not enough; keep extending or the two cards stay identical.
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

        // Each member takes its own shortest unique suffix; lengths need not match.
        assertEquals(
            listOf("X/A/Show", "Y/A/Show", "B/Show"),
            result.map { it.folderPathHint },
        )
    }

    @Test
    fun `an opaque saf id still yields a distinguishable hint`() {
        // Document ids are opaque and not parsed by official definition; a short hash still tells two same-named directories apart.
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

        // The path lives in the title; the subtitle still only expresses the count.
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
        // The nav argument carries the identity; showing it directly would expose the ms: prefix and encoding to users.
        assertEquals("Movies/Show1/S1", folderReadableLabel("ms:Movies/Show1/S1", "S1"))
        assertEquals("S1", folderReadableLabel("legacy:S1", "S1"))
        // SAF document ids are unreadable; fall back to the directory name.
        assertEquals("S1", folderReadableLabel("saf:primary%3AShow%2FS1", "S1"))
        // Missing identity falls back to the directory name; the special 'All videos' case is handled by the caller via a null identity.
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
