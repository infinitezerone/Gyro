package dev.gyro.core.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SrtFormatter
import java.security.MessageDigest
import java.util.Locale

enum class TextSubtitleFormat {
    SRT,
    VTT,
    ASS,
}

/**
 * Unified text subtitle parser & formatter for whole-track translation (SRT, WebVTT, ASS/SSA).
 *
 * - Preserves ASS/SSA headers, `[V4+ Styles]`, comments, drawing commands (`\p1`), and leading
 *   override tags (`{\an8\pos(...)}`) while extracting clean dialogue text for LLM translation.
 * - Converts SRT and WebVTT to standard UTF-8 `.srt` (bilingual or translated-only).
 * - Computes [contentSha256] over normalized source text for translation deduplication caching.
 */
class TextSubtitleDocument private constructor(
    val format: TextSubtitleFormat,
    val contentSha256: String,
    val items: List<TranslatableCue>,
    private val srtCues: List<LiveSubtitleCue>,
    private val assLines: List<String>,
    private val assSlots: List<AssDialogueSlot>,
) {
    data class TranslatableCue(
        val id: Int,
        val startMs: Long,
        val plainText: String,
    )

    private data class AssDialogueSlot(
        val id: Int,
        val lineIndex: Int,
        val prefixWithCommaCount: Int,
        val rawFieldsPrefix: String,
        val leadingTags: String,
        val rawBody: String,
        val plainText: String,
    )

    val outputExtension: String
        get() = if (format == TextSubtitleFormat.ASS) "ass" else "srt"

    fun render(
        translations: Map<Int, String>,
        bilingual: Boolean,
    ): String = when (format) {
        TextSubtitleFormat.ASS -> renderAss(translations, bilingual)
        TextSubtitleFormat.SRT, TextSubtitleFormat.VTT -> renderSrt(translations, bilingual)
    }

    private fun renderSrt(
        translations: Map<Int, String>,
        bilingual: Boolean,
    ): String {
        val merged = srtCues.mapIndexed { index, cue ->
            val translated = translations[index]?.trim()?.takeIf { it.isNotEmpty() }
            cue.copy(translatedText = translated)
        }
        return SrtFormatter.format(merged, bilingual = bilingual)
    }

    private fun renderAss(
        translations: Map<Int, String>,
        bilingual: Boolean,
    ): String {
        if (assLines.isEmpty()) return ""
        val slotByLine = assSlots.associateBy { it.lineIndex }
        return buildString {
            assLines.forEachIndexed { index, line ->
                val slot = slotByLine[index]
                val translated = slot?.let { translations[it.id]?.trim()?.takeIf { s -> s.isNotEmpty() } }
                if (slot != null && translated != null) {
                    val safeTranslated = translated
                        .replace("\r\n", "\n")
                        .replace('\r', '\n')
                        .replace("\n", "\\N")
                    append(slot.rawFieldsPrefix)
                    append(slot.leadingTags)
                    append(safeTranslated)
                    if (bilingual && slot.rawBody.isNotBlank()) {
                        append("\\N")
                        append(slot.rawBody)
                    }
                } else {
                    append(line)
                }
                if (index < assLines.lastIndex) append('\n')
            }
        }
    }

    companion object {
        private val srtRangeRegex = Regex(
            """(\d{1,3}:\d{2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,3}:\d{2}:\d{2}[,.]\d{1,3}).*""",
        )
        private val srtTimeRegex = Regex("""(\d{1,3}):(\d{2}):(\d{2})[,.](\d{1,3})""")
        private val vttRangeRegex = Regex(
            """((?:\d{1,3}:)?\d{2}:\d{2}\.\d{1,3})\s*-->\s*((?:\d{1,3}:)?\d{2}:\d{2}\.\d{1,3}).*""",
        )
        private val vttTimeRegex = Regex("""(?:(\d{1,3}):)?(\d{2}):(\d{2})\.(\d{1,3})""")
        private val htmlOrVttTagRegex = Regex("""<[^>]{1,128}>""")
        private val assOverrideBlockRegex = Regex("""\{[^}]*\}""")
        private val assLeadingTagsRegex = Regex("""^(?:\{[^}]*\})+""")
        private val assDrawingTagRegex = Regex("""\{[^}]*\\p[1-9][^}]*\}""", RegexOption.IGNORE_CASE)
        private val assTimestampRegex = Regex("""(\d+):(\d{2}):(\d{2})\.(\d{2,3})""")

        fun parse(
            raw: String,
            formatHint: String? = null,
        ): TextSubtitleDocument {
            val normalized = raw
                .removePrefix("\uFEFF")
                .replace("\r\n", "\n")
                .replace('\r', '\n')
            val hash = sha256Hex(normalized)
            val format = detectFormat(normalized, formatHint)
            return when (format) {
                TextSubtitleFormat.ASS -> parseAss(normalized, hash)
                TextSubtitleFormat.VTT -> parseVtt(normalized, hash)
                TextSubtitleFormat.SRT -> parseSrt(normalized, hash)
            }
        }

        private fun detectFormat(normalized: String, formatHint: String?): TextSubtitleFormat {
            val hint = formatHint?.trim()?.lowercase(Locale.ROOT).orEmpty()
            when {
                hint == "ass" || hint == "ssa" || hint.endsWith(".ass") || hint.endsWith(".ssa") ->
                    return TextSubtitleFormat.ASS
                hint == "vtt" || hint.endsWith(".vtt") ->
                    return TextSubtitleFormat.VTT
                hint == "srt" || hint.endsWith(".srt") ->
                    return TextSubtitleFormat.SRT
            }
            val head = normalized.lineSequence().take(30).joinToString("\n")
            if (head.contains("[Script Info]", ignoreCase = true) ||
                head.contains("Dialogue:", ignoreCase = true)
            ) {
                return TextSubtitleFormat.ASS
            }
            if (head.trimStart().startsWith("WEBVTT", ignoreCase = true)) {
                return TextSubtitleFormat.VTT
            }
            return TextSubtitleFormat.SRT
        }

        private fun parseSrt(normalized: String, hash: String): TextSubtitleDocument {
            if (normalized.isBlank()) {
                return emptyDocument(TextSubtitleFormat.SRT, hash)
            }
            val cues = mutableListOf<LiveSubtitleCue>()
            val items = mutableListOf<TranslatableCue>()
            val blocks = normalized.trim().split(Regex("""\n\s*\n+"""))
            for (block in blocks) {
                val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.size < 2) continue
                val timeIdx = lines.indexOfFirst { srtRangeRegex.matches(it) }
                if (timeIdx < 0) continue
                val match = srtRangeRegex.matchEntire(lines[timeIdx]) ?: continue
                val startMs = parseSrtTime(match.groupValues[1]) ?: continue
                val endMs = parseSrtTime(match.groupValues[2]) ?: continue
                if (endMs <= startMs) continue

                val rawText = lines.drop(timeIdx + 1).joinToString(" ").trim()
                val plainText = cleanPlainSubtitleText(rawText)
                if (plainText.isEmpty()) continue

                val id = cues.size
                cues += LiveSubtitleCue(startMs = startMs, endMs = endMs, originalText = plainText)
                if (SubtitleTextPreprocessor.isTranslatable(plainText)) {
                    items += TranslatableCue(id = id, startMs = startMs, plainText = plainText)
                }
            }
            return TextSubtitleDocument(
                format = TextSubtitleFormat.SRT,
                contentSha256 = hash,
                items = items,
                srtCues = cues,
                assLines = emptyList(),
                assSlots = emptyList(),
            )
        }

        private fun parseVtt(normalized: String, hash: String): TextSubtitleDocument {
            if (normalized.isBlank()) {
                return emptyDocument(TextSubtitleFormat.VTT, hash)
            }
            val cues = mutableListOf<LiveSubtitleCue>()
            val items = mutableListOf<TranslatableCue>()
            val blocks = normalized.trim().split(Regex("""\n\s*\n+"""))
            for (block in blocks) {
                val cue = parseVttBlock(block) ?: continue
                val id = cues.size
                cues += cue
                if (SubtitleTextPreprocessor.isTranslatable(cue.originalText)) {
                    items += TranslatableCue(id = id, startMs = cue.startMs, plainText = cue.originalText)
                }
            }
            return TextSubtitleDocument(
                format = TextSubtitleFormat.VTT,
                contentSha256 = hash,
                items = items,
                srtCues = cues,
                assLines = emptyList(),
                assSlots = emptyList(),
            )
        }

        private fun isVttHeaderBlock(firstLine: String): Boolean =
            firstLine.startsWith("WEBVTT", ignoreCase = true) ||
                firstLine.startsWith("NOTE", ignoreCase = true) ||
                firstLine.startsWith("STYLE", ignoreCase = true) ||
                firstLine.startsWith("REGION", ignoreCase = true)

        private fun parseVttBlock(block: String): LiveSubtitleCue? {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty() || isVttHeaderBlock(lines.first())) return null
            val timeIdx = lines.indexOfFirst { vttRangeRegex.matches(it) }
            if (timeIdx < 0) return null
            val match = vttRangeRegex.matchEntire(lines[timeIdx]) ?: return null
            val startMs = parseVttTime(match.groupValues[1]) ?: return null
            val endMs = parseVttTime(match.groupValues[2]) ?: return null
            if (endMs <= startMs) return null

            val rawText = lines.drop(timeIdx + 1).joinToString(" ").trim()
            val plainText = cleanPlainSubtitleText(rawText)
            if (plainText.isEmpty()) return null
            return LiveSubtitleCue(startMs = startMs, endMs = endMs, originalText = plainText)
        }

        private fun parseAss(normalized: String, hash: String): TextSubtitleDocument {
            val lines = normalized.lines()
            var inEvents = false
            var textFieldIndex = 9
            var startFieldIndex = 1
            var fieldCount = 10

            val slots = mutableListOf<AssDialogueSlot>()
            val items = mutableListOf<TranslatableCue>()

            lines.forEachIndexed { lineIndex, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    inEvents = trimmed.equals("[Events]", ignoreCase = true)
                    return@forEachIndexed
                }
                if (!inEvents) return@forEachIndexed
                if (trimmed.startsWith("Format:", ignoreCase = true)) {
                    val cols = trimmed.substringAfter(":").split(",").map { it.trim().lowercase(Locale.ROOT) }
                    if (cols.isNotEmpty()) {
                        fieldCount = cols.size
                        val tIdx = cols.indexOf("text")
                        if (tIdx >= 0) textFieldIndex = tIdx
                        val sIdx = cols.indexOf("start")
                        if (sIdx >= 0) startFieldIndex = sIdx
                    }
                    return@forEachIndexed
                }
                if (!trimmed.startsWith("Dialogue:", ignoreCase = true)) return@forEachIndexed

                val colonIdx = line.indexOf(':')
                if (colonIdx < 0) return@forEachIndexed
                val bodyStart = colonIdx + 1
                val splitPoint = findNthCommaAfter(line, bodyStart, textFieldIndex) ?: return@forEachIndexed
                val rawFieldsPrefix = line.substring(0, splitPoint + 1)
                val rawDialogueText = line.substring(splitPoint + 1)

                if (assDrawingTagRegex.containsMatchIn(rawDialogueText)) return@forEachIndexed

                val leadingTags = assLeadingTagsRegex.find(rawDialogueText)?.value.orEmpty()
                val rawBody = rawDialogueText.removePrefix(leadingTags)
                val plainText = cleanAssDialogueText(rawBody)
                if (!SubtitleTextPreprocessor.isTranslatable(plainText)) return@forEachIndexed

                val fieldsOnly = line.substring(bodyStart, splitPoint).split(',')
                val startMs = fieldsOnly.getOrNull(startFieldIndex)?.let(::parseAssTime) ?: 0L
                val id = slots.size
                slots += AssDialogueSlot(
                    id = id,
                    lineIndex = lineIndex,
                    prefixWithCommaCount = fieldCount - 1,
                    rawFieldsPrefix = rawFieldsPrefix,
                    leadingTags = leadingTags,
                    rawBody = rawBody,
                    plainText = plainText,
                )
                items += TranslatableCue(id = id, startMs = startMs, plainText = plainText)
            }

            return TextSubtitleDocument(
                format = TextSubtitleFormat.ASS,
                contentSha256 = hash,
                items = items,
                srtCues = emptyList(),
                assLines = lines,
                assSlots = slots,
            )
        }

        private fun findNthCommaAfter(line: String, startIndex: Int, commaOrdinal: Int): Int? {
            if (commaOrdinal <= 0) return startIndex - 1
            var seen = 0
            for (i in startIndex until line.length) {
                if (line[i] == ',') {
                    seen++
                    if (seen == commaOrdinal) return i
                }
            }
            return null
        }

        private fun cleanPlainSubtitleText(raw: String): String {
            return raw
                .replace(assOverrideBlockRegex, " ")
                .replace(htmlOrVttTagRegex, " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        private fun cleanAssDialogueText(rawBody: String): String {
            return rawBody
                .replace(assOverrideBlockRegex, "")
                .replace("\\N", " ")
                .replace("\\n", " ")
                .replace("\\h", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        private fun parseSrtTime(raw: String): Long? {
            val m = srtTimeRegex.matchEntire(raw.trim()) ?: return null
            val h = m.groupValues[1].toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: return null
            val s = m.groupValues[3].toLongOrNull() ?: return null
            val ms = parseMillisFraction(m.groupValues[4])
            return h * 3_600_000L + min * 60_000L + s * 1_000L + ms
        }

        private fun parseVttTime(raw: String): Long? {
            val m = vttTimeRegex.matchEntire(raw.trim()) ?: return null
            val h = m.groupValues[1].takeIf { it.isNotEmpty() }?.toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLongOrNull() ?: return null
            val s = m.groupValues[3].toLongOrNull() ?: return null
            val ms = parseMillisFraction(m.groupValues[4])
            return h * 3_600_000L + min * 60_000L + s * 1_000L + ms
        }

        private fun parseAssTime(raw: String): Long? {
            val m = assTimestampRegex.matchEntire(raw.trim()) ?: return null
            val h = m.groupValues[1].toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: return null
            val s = m.groupValues[3].toLongOrNull() ?: return null
            val frac = m.groupValues[4]
            val ms = if (frac.length == 2) frac.toLong() * 10L else frac.take(3).toLong()
            return h * 3_600_000L + min * 60_000L + s * 1_000L + ms
        }

        private fun parseMillisFraction(frac: String): Long = when (frac.length) {
            1 -> frac.toLong() * 100L
            2 -> frac.toLong() * 10L
            else -> frac.take(3).toLong()
        }

        private fun emptyDocument(format: TextSubtitleFormat, hash: String) = TextSubtitleDocument(
            format = format,
            contentSha256 = hash,
            items = emptyList(),
            srtCues = emptyList(),
            assLines = emptyList(),
            assSlots = emptyList(),
        )

        private fun sha256Hex(text: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
