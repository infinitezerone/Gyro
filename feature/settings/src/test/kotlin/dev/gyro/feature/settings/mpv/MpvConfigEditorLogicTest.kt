package dev.gyro.feature.settings.mpv

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvConfigEditorLogicTest {

    @Test
    fun computeMpvCompletions_matchesKeyPrefixAndExcludesProtectedKeys() {
        val debCandidates = computeMpvCompletions("deb", cursorOffset = 3)
        assertTrue(debCandidates.any { it.label == "deband" && it.insertText == "deband=" })
        assertTrue(debCandidates.any { it.label == "deband-threshold" })

        val voCandidates = computeMpvCompletions("vo", cursorOffset = 2)
        assertFalse(voCandidates.any { it.label == "vo" })

        assertTrue(computeMpvCompletions("# deb", cursorOffset = 5).isEmpty())
        assertTrue(computeMpvCompletions("[high-quality]", cursorOffset = 5).isEmpty())
        assertTrue(computeMpvCompletions("", cursorOffset = 0).isEmpty())
    }

    @Test
    fun computeMpvCompletions_suggestsValuesAfterEqualsAndDismissesExactMatch() {
        val text = "tone-mapping=bt"
        val candidates = computeMpvCompletions(text, cursorOffset = text.length)
        assertEquals(listOf("bt.2390", "bt.2446a"), candidates.map { it.label })

        val exact = "deband=yes"
        assertTrue(computeMpvCompletions(exact, cursorOffset = exact.length).isEmpty())

        val inComment = "deband=y # comment"
        assertTrue(computeMpvCompletions(inComment, cursorOffset = inComment.length).isEmpty())
    }

    @Test
    fun toggleCommentAtSelection_handlesSingleMultiAndMixedLines() {
        val state = TextFieldState("scale=spline36\ndeband=yes", TextRange(0))
        state.toggleCommentAtSelection()
        assertEquals("# scale=spline36\ndeband=yes", state.text.toString())

        state.toggleCommentAtSelection()
        assertEquals("scale=spline36\ndeband=yes", state.text.toString())

        // Multi-line mixed (one commented, one active): comment all non-blank lines.
        val mixed = TextFieldState("# scale=spline36\ndeband=yes\n", TextRange(0, 27))
        mixed.toggleCommentAtSelection()
        assertEquals("# # scale=spline36\n# deband=yes\n", mixed.text.toString())

        // Selecting all commented lines uncomments them together.
        val commented = TextFieldState("# scale=spline36\n# deband=yes", TextRange(0, 29))
        commented.toggleCommentAtSelection()
        assertEquals("scale=spline36\ndeband=yes", commented.text.toString())
    }

    @Test
    fun commentProtectedLines_commentsOnlyActiveProtectedKeysAndSupportsUndo() {
        val initial = "# vo=gpu\nvo=gpu-next\nscale=ewa_lanczos\n--no-hdr-output\n"
        val state = TextFieldState(initial, TextRange(0))

        val changed = state.commentProtectedLines()
        assertEquals(2, changed)
        assertEquals(
            "# vo=gpu\n# vo=gpu-next\nscale=ewa_lanczos\n# --no-hdr-output\n",
            state.text.toString(),
        )
        assertTrue(state.undoState.canUndo)
        state.undoState.undo()
        assertEquals(initial, state.text.toString())
    }

    @Test
    fun applyCompletionAndMoveCursorToLine_updateTextAndCaret() {
        val state = TextFieldState("line1\ndeb\nline3", TextRange(9))
        val candidate = computeMpvCompletions(state.text, cursorOffset = 9).first { it.label == "deband" }
        state.applyCompletion(candidate)
        assertEquals("line1\ndeband=\nline3", state.text.toString())
        assertEquals(TextRange(13), state.selection)

        state.moveCursorToLine(3)
        assertEquals(TextRange(14), state.selection)
        assertEquals(3, activeLogicalLineForOffset(state.text, state.selection.end))
    }

    @Test
    fun analyzeMpvConfigLines_mapsSeveritiesAndFirstOffendingLines() {
        val input = """
            # comment
            [hdr]
            vo=gpu
            scale=ewa_lanczos
            glsl-shaders-append=a.glsl
            glsl-shaders-append=b.glsl
        """.trimIndent()

        val diagnostics = analyzeMpvConfigLines(input)
        assertEquals(3, diagnostics.firstProtectedLine)
        assertEquals(2, diagnostics.firstSectionLine)
        assertEquals(6, diagnostics.firstRepeatedListLine)
        assertEquals(4, diagnostics.firstOverridingLine)
        assertEquals(MpvLineSeverity.WARNING, diagnostics.lineSeverities[2])
        assertEquals(MpvLineSeverity.ERROR, diagnostics.lineSeverities[3])
        assertEquals(MpvLineSeverity.INFO, diagnostics.lineSeverities[4])
        assertEquals(MpvLineSeverity.WARNING, diagnostics.lineSeverities[6])
    }
}
