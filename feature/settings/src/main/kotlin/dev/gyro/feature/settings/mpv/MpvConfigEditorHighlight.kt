package dev.gyro.feature.settings.mpv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.insert
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.model.MpvConfig
import java.util.Locale

internal const val MAX_HIGHLIGHT_CHARS = 16_384

internal data class MpvHighlightPalette(
    val comment: Color,
    val section: Color,
    val key: Color,
    val overridingKey: Color,
    val protectedKey: Color,
    val operator: Color,
    val quotedValue: Color,
)

/**
 * Lightweight Compose [OutputTransformation] for `mpv.conf` syntax highlighting.
 *
 * Styles are applied directly on the [TextFieldBuffer] without altering text length or cursor
 * offsets. Large payloads above [MAX_HIGHLIGHT_CHARS] skip styling to keep typing responsive.
 */
internal class MpvConfigOutputTransformation(
    private val palette: MpvHighlightPalette,
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val total = length
        if (total == 0 || total > MAX_HIGHLIGHT_CHARS) return
        val text = asCharSequence()
        var lineStart = 0
        while (lineStart < total) {
            var lineEnd = lineStart
            while (lineEnd < total && text[lineEnd] != '\n') lineEnd++
            styleLine(text, lineStart, lineEnd, palette)
            lineStart = lineEnd + 1
        }
    }
}

private fun TextFieldBuffer.styleLine(
    text: CharSequence,
    lineStart: Int,
    lineEnd: Int,
    palette: MpvHighlightPalette,
) {
    var contentStart = lineStart
    while (contentStart < lineEnd && text[contentStart].isWhitespace()) contentStart++
    if (contentStart >= lineEnd) return

    var contentEnd = lineEnd
    while (contentEnd > contentStart && text[contentEnd - 1].isWhitespace()) contentEnd--

    if (text[contentStart] == '#') {
        addStyle(SpanStyle(color = palette.comment), lineStart, lineEnd)
        return
    }
    if (text[contentStart] == '[' && text[contentEnd - 1] == ']') {
        addStyle(
            SpanStyle(color = palette.section, fontWeight = FontWeight.SemiBold),
            contentStart,
            contentEnd,
        )
        return
    }

    val eqIndex = indexOfChar(text, '=', contentStart, lineEnd)
    if (eqIndex > contentStart) {
        val keyEnd = trimTrailingWhitespace(text, contentStart, eqIndex)
        styleKey(text, contentStart, keyEnd, palette)
        addStyle(SpanStyle(color = palette.operator), eqIndex, eqIndex + 1)
        styleValueAndInlineComment(text, eqIndex + 1, lineEnd, palette)
    } else {
        val commentIdx = findInlineComment(text, contentStart, lineEnd)
        val flagEnd = trimTrailingWhitespace(text, contentStart, if (commentIdx >= 0) commentIdx else lineEnd)
        if (flagEnd > contentStart) {
            styleKey(text, contentStart, flagEnd, palette)
        }
        if (commentIdx >= 0) {
            addStyle(SpanStyle(color = palette.comment), commentIdx, lineEnd)
        }
    }
}

private fun TextFieldBuffer.styleKey(
    text: CharSequence,
    start: Int,
    end: Int,
    palette: MpvHighlightPalette,
) {
    if (end <= start) return
    val raw = text.subSequence(start, end).toString().removePrefix("--").trim().lowercase(Locale.ROOT)
    val normalized = if (raw.startsWith("no-") && !raw.contains('=')) raw.drop(3).trim() else raw
    val style = when (normalized) {
        in MpvConfig.PROTECTED_KEYS -> SpanStyle(
            color = palette.protectedKey,
            textDecoration = TextDecoration.LineThrough,
        )
        in MpvConfig.UI_OVERRIDABLE_KEYS -> SpanStyle(color = palette.overridingKey)
        else -> SpanStyle(color = palette.key)
    }
    addStyle(style, start, end)
}

private fun TextFieldBuffer.styleValueAndInlineComment(
    text: CharSequence,
    start: Int,
    lineEnd: Int,
    palette: MpvHighlightPalette,
) {
    var valStart = start
    while (valStart < lineEnd && text[valStart].isWhitespace()) valStart++
    if (valStart >= lineEnd) return

    val commentIdx = findInlineComment(text, valStart, lineEnd)
    val valEnd = trimTrailingWhitespace(text, valStart, if (commentIdx >= 0) commentIdx else lineEnd)
    if (valEnd - valStart >= 2) {
        val first = text[valStart]
        val last = text[valEnd - 1]
        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
            addStyle(SpanStyle(color = palette.quotedValue), valStart, valEnd)
        }
    }
    if (commentIdx >= 0) {
        addStyle(SpanStyle(color = palette.comment), commentIdx, lineEnd)
    }
}

private fun indexOfChar(text: CharSequence, target: Char, start: Int, end: Int): Int {
    for (i in start until end) {
        if (text[i] == target) return i
    }
    return -1
}

private fun trimTrailingWhitespace(text: CharSequence, start: Int, end: Int): Int {
    var cursor = end
    while (cursor > start && text[cursor - 1].isWhitespace()) cursor--
    return cursor
}

private fun findInlineComment(text: CharSequence, start: Int, end: Int): Int {
    var inSingle = false
    var inDouble = false
    for (i in start until end) {
        val c = text[i]
        when {
            c == '\'' && !inDouble -> inSingle = !inSingle
            c == '"' && !inSingle -> inDouble = !inDouble
            c == '#' && !inSingle && !inDouble && i > start && text[i - 1].isWhitespace() -> return i
        }
    }
    return -1
}

/**
 * Returns the 1-based logical line number containing [offset].
 */
internal fun activeLogicalLineForOffset(text: CharSequence, offset: Int): Int {
    val safeOffset = offset.coerceIn(0, text.length)
    var line = 1
    for (i in 0 until safeOffset) {
        if (text[i] == '\n') line++
    }
    return line
}

/**
 * Inserts [snippet] cleanly on its own line at the current cursor position in this [TextFieldState].
 * Participates natively in [TextFieldState.undoState].
 */
internal fun TextFieldState.insertSnippetAtCursor(snippet: String) {
    edit {
        val insertPos = selection.end.coerceIn(0, length)
        val needsLeadingNewline = insertPos > 0 && charAt(insertPos - 1) != '\n'
        val needsTrailingNewline = insertPos == length || charAt(insertPos) != '\n'
        val payload = buildString {
            if (needsLeadingNewline) append('\n')
            append(snippet)
            if (needsTrailingNewline) append('\n')
        }
        insert(insertPos, payload)
        selection = TextRange(insertPos + payload.length)
    }
}

/**
 * Inserts a raw [token] (such as `=` or `-`) at the current selection in this [TextFieldState].
 */
internal fun TextFieldState.insertTextAtCursor(token: String) {
    edit {
        val start = selection.min.coerceIn(0, length)
        val end = selection.max.coerceIn(start, length)
        replace(start, end, token)
        selection = TextRange(start + token.length)
    }
}

/**
 * Applies an autocomplete [candidate] atomically within [TextFieldState.undoState].
 */
internal fun TextFieldState.applyCompletion(candidate: MpvCompletionCandidate) {
    edit {
        val start = candidate.replaceStart.coerceIn(0, length)
        val end = candidate.replaceEnd.coerceIn(start, length)
        replace(start, end, candidate.insertText)
        selection = TextRange(start + candidate.insertText.length)
    }
}

/**
 * Toggles `# ` line comments on every line touched by the current selection as one atomic undo step.
 */
internal fun TextFieldState.toggleCommentAtSelection() {
    edit {
        val text = asCharSequence()
        val selMin = selection.min.coerceIn(0, length)
        val selMax = selection.max.coerceIn(selMin, length)

        var blockStart = selMin
        while (blockStart > 0 && text[blockStart - 1] != '\n') blockStart--

        // When a multi-line selection ends exactly at the start of the next line, don't include that line.
        val effectiveMax = if (selMax > selMin && selMax > 0 && text[selMax - 1] == '\n') {
            selMax - 1
        } else {
            selMax
        }
        var blockEnd = effectiveMax
        while (blockEnd < length && text[blockEnd] != '\n') blockEnd++

        val lines = text.subSequence(blockStart, blockEnd).toString().split('\n')
        val nonBlankLines = lines.filter { it.isNotBlank() }
        val shouldUncomment = nonBlankLines.isNotEmpty() && nonBlankLines.all { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("#")
        }

        val updatedLines = if (lines.size == 1 && lines[0].isBlank()) {
            if (lines[0].trimStart().startsWith("#")) listOf("") else listOf("# ")
        } else {
            lines.map { line ->
                if (line.isBlank()) {
                    line
                } else if (shouldUncomment) {
                    val hashIdx = line.indexOf('#')
                    val afterHash = if (hashIdx + 1 < line.length && line[hashIdx + 1] == ' ') {
                        hashIdx + 2
                    } else {
                        hashIdx + 1
                    }
                    line.removeRange(hashIdx, afterHash)
                } else {
                    "# $line"
                }
            }
        }

        val replacement = updatedLines.joinToString("\n")
        val delta = replacement.length - (blockEnd - blockStart)
        replace(blockStart, blockEnd, replacement)
        val newCursor = (selMax + delta).coerceIn(blockStart, blockStart + replacement.length)
        selection = if (selMin == selMax) {
            TextRange(newCursor)
        } else {
            TextRange(blockStart, blockStart + replacement.length)
        }
    }
}

/**
 * Comments out every active line whose normalized key belongs to [MpvConfig.PROTECTED_KEYS] in a
 * single atomic edit. Returns the number of lines commented.
 */
internal fun TextFieldState.commentProtectedLines(): Int {
    var count = 0
    edit {
        val text = asCharSequence()
        val lineRanges = mutableListOf<IntRange>()
        var lineStart = 0
        val total = length
        while (lineStart <= total) {
            var lineEnd = lineStart
            while (lineEnd < total && text[lineEnd] != '\n') lineEnd++
            val key = extractNormalizedActiveKey(text.subSequence(lineStart, lineEnd))
            if (key != null && key in MpvConfig.PROTECTED_KEYS) {
                lineRanges.add(lineStart..lineEnd)
            }
            if (lineEnd == total) break
            lineStart = lineEnd + 1
        }
        if (lineRanges.isEmpty()) return@edit
        count = lineRanges.size
        // Iterate backwards so earlier line offsets stay valid while inserting `# `.
        for (i in lineRanges.lastIndex downTo 0) {
            val start = lineRanges[i].first
            insert(start, "# ")
        }
    }
    return count
}

/**
 * Moves the caret to the start of the 1-based [lineNumber].
 */
internal fun TextFieldState.moveCursorToLine(lineNumber: Int) {
    if (lineNumber <= 1) {
        edit { selection = TextRange(0) }
        return
    }
    edit {
        val text = asCharSequence()
        var currentLine = 1
        var offset = 0
        while (offset < length && currentLine < lineNumber) {
            if (text[offset] == '\n') currentLine++
            offset++
        }
        selection = TextRange(offset.coerceIn(0, length))
    }
}

/**
 * Viewport-culled line number gutter synchronized to [BasicTextField]'s [scrollOffsetPx] and
 * [textLayoutResult]. Numbers only logical lines (handles soft-wrapping accurately), highlights
 * [activeLogicalLine], and renders compact severity dots for diagnostic lines.
 */
@Composable
internal fun EditorLineNumberGutter(
    textLayoutResult: TextLayoutResult?,
    scrollOffsetPx: Int,
    logicalLineCount: Int,
    textMeasurer: TextMeasurer,
    lineNumberColor: Color,
    dividerColor: Color,
    modifier: Modifier = Modifier,
    activeLogicalLine: Int = 1,
    activeLineColor: Color = lineNumberColor,
    errorColor: Color = lineNumberColor,
    warningColor: Color = lineNumberColor,
    lineSeverities: Map<Int, MpvLineSeverity> = emptyMap(),
) {
    val digits = logicalLineCount.coerceAtLeast(1).toString().length.coerceAtLeast(2)
    val gutterWidth = (digits * 8 + 18).dp
    val baseStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.5.sp,
        lineHeight = 20.sp,
        color = lineNumberColor,
    )
    val activeStyle = baseStyle.copy(
        color = activeLineColor,
        fontWeight = FontWeight.SemiBold,
    )
    Canvas(
        modifier = modifier
            .width(gutterWidth)
            .fillMaxHeight(),
    ) {
        drawLine(
            color = dividerColor,
            start = Offset(size.width - 0.5f, 0f),
            end = Offset(size.width - 0.5f, size.height),
            strokeWidth = 1f,
        )
        val layout = textLayoutResult ?: return@Canvas
        val text = layout.layoutInput.text
        val visualLines = layout.lineCount
        val rightPadding = 7.dp.toPx()
        val dotRadius = 2.5.dp.toPx()
        val dotCenterX = 5.dp.toPx()

        clipRect {
            var logicalLine = 1
            for (visualIdx in 0 until visualLines) {
                val startOffset = layout.getLineStart(visualIdx)
                val isNewLogicalLine = startOffset == 0 ||
                    (startOffset <= text.length && text[startOffset - 1] == '\n')
                val top = layout.getLineTop(visualIdx) - scrollOffsetPx
                val bottom = layout.getLineBottom(visualIdx) - scrollOffsetPx
                if (isNewLogicalLine && bottom >= 0f && top <= size.height) {
                    val isActive = logicalLine == activeLogicalLine
                    val lineCenterY = (top + bottom) / 2f
                    when (lineSeverities[logicalLine]) {
                        MpvLineSeverity.ERROR -> drawCircle(
                            color = errorColor,
                            radius = dotRadius,
                            center = Offset(dotCenterX, lineCenterY),
                        )
                        MpvLineSeverity.WARNING -> drawCircle(
                            color = warningColor,
                            radius = dotRadius,
                            center = Offset(dotCenterX, lineCenterY),
                        )
                        MpvLineSeverity.INFO, null -> Unit
                    }
                    val label = textMeasurer.measure(
                        text = logicalLine.toString(),
                        style = if (isActive) activeStyle else baseStyle,
                    )
                    val x = (size.width - rightPadding - label.size.width).coerceAtLeast(dotCenterX + dotRadius + 2f)
                    val y = top + (bottom - top - label.size.height) / 2f
                    drawText(label, topLeft = Offset(x, y))
                }
                if (isNewLogicalLine) logicalLine++
                if (top > size.height) break
            }
        }
    }
}
