package dev.gyro.feature.settings.mpv

import dev.gyro.core.model.MpvConfig
import java.util.Locale

/**
 * Metadata for a curated, non-protected mpv option surfaced in inline editor autocomplete.
 *
 * `isHotApply` mirrors `core/engine`'s `MpvOption.isHotApply` so users can tell at a glance
 * whether saving takes effect immediately or on the next playback session.
 */
internal data class MpvOptionSpec(
    val key: String,
    val values: List<String>,
    val hint: String,
    val isHotApply: Boolean,
)

/**
 * Single suggestion item produced by [computeMpvCompletions].
 */
internal data class MpvCompletionCandidate(
    val label: String,
    val insertText: String,
    val hint: String,
    val isHotApply: Boolean?,
    val replaceStart: Int,
    val replaceEnd: Int,
)

internal enum class MpvLineSeverity {
    ERROR,
    WARNING,
    INFO,
}

internal data class MpvConfigLineDiagnostics(
    val lineSeverities: Map<Int, MpvLineSeverity> = emptyMap(),
    val firstProtectedLine: Int? = null,
    val firstRejectedLine: Int? = null,
    val firstSectionLine: Int? = null,
    val firstRepeatedListLine: Int? = null,
    val firstOverridingLine: Int? = null,
)

private val LIST_OPERATOR_SUFFIXES = listOf("-append", "-add", "-pre", "-remove", "-toggle")

/**
 * Curated high-frequency mpv options safe to configure on Android/libmpv inside Gyro.
 *
 * Protected engine invariants (`MpvConfig.PROTECTED_KEYS`) are deliberately excluded.
 */
internal val MPV_OPTION_CATALOG: List<MpvOptionSpec> = listOf(
    // Scaling & image quality
    MpvOptionSpec(
        key = "scale",
        values = listOf("ewa_lanczos", "ewa_lanczossharp", "spline36", "spline64", "bicubic", "bilinear", "lanczos", "mitchell"),
        hint = "Luma upscaler",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "cscale",
        values = listOf("ewa_lanczos", "spline36", "bicubic", "bilinear", "lanczos", "mitchell"),
        hint = "Chroma scaler",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "dscale",
        values = listOf("mitchell", "catmull_rom", "spline36", "bilinear", "hermite", "robidoux"),
        hint = "Downscaler",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "correct-downscaling",
        values = listOf("yes", "no"),
        hint = "Adaptive downscale filter",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "linear-downscaling",
        values = listOf("yes", "no"),
        hint = "Downscale in linear light",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sigmoid-upscaling",
        values = listOf("yes", "no"),
        hint = "Reduce ringing on upscale",
        isHotApply = true,
    ),
    // Debanding
    MpvOptionSpec(
        key = "deband",
        values = listOf("yes", "no"),
        hint = "Reduce color banding",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "deband-iterations",
        values = listOf("1", "2", "3", "4"),
        hint = "Deband passes (1-16)",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "deband-threshold",
        values = listOf("32", "48", "64"),
        hint = "Deband cutoff (0-4096)",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "deband-radius",
        values = listOf("12", "16", "24"),
        hint = "Deband range (1-64)",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "deband-grain",
        values = listOf("16", "32", "48"),
        hint = "Anti-banding grain (0-4096)",
        isHotApply = true,
    ),
    // Color & HDR
    MpvOptionSpec(
        key = "tone-mapping",
        values = listOf("auto", "spline", "bt.2390", "bt.2446a", "reinhard", "mobius", "hable", "clip"),
        hint = "HDR tone-mapping curve",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "gamut-mapping-mode",
        values = listOf("auto", "perceptual", "relative", "clip", "saturation", "desaturate"),
        hint = "Color gamut mapping",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "inverse-tone-mapping",
        values = listOf("yes", "no"),
        hint = "Expand SDR to HDR",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "dither-depth",
        values = listOf("auto", "8", "10", "no"),
        hint = "Output dither bit depth",
        isHotApply = false,
    ),
    // Decoding & sync
    MpvOptionSpec(
        key = "hwdec",
        values = listOf("mediacodec", "mediacodec-copy", "auto", "no"),
        hint = "Hardware decoder mode",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "deinterlace",
        values = listOf("yes", "no", "auto"),
        hint = "Deinterlace video",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "video-sync",
        values = listOf("audio", "display-resample", "display-tempo"),
        hint = "Frame timing sync mode",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "interpolation",
        values = listOf("yes", "no"),
        hint = "Temporal frame blending",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "tscale",
        values = listOf("oversample", "linear", "catmull_rom", "mitchell", "sphinx"),
        hint = "Interpolation filter",
        isHotApply = false,
    ),
    // Demuxer cache & network
    MpvOptionSpec(
        key = "demuxer-max-bytes",
        values = listOf("64MiB", "150MiB", "300MiB", "500MiB"),
        hint = "Forward demuxer cache",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "demuxer-max-back-bytes",
        values = listOf("32MiB", "64MiB", "150MiB"),
        hint = "Backward seek cache",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "demuxer-readahead-secs",
        values = listOf("10", "30", "60", "120"),
        hint = "Readahead duration (s)",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "demuxer-seekable-cache",
        values = listOf("yes", "no", "auto"),
        hint = "Keep seekable buffer",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "cache-pause-wait",
        values = listOf("1", "2", "5"),
        hint = "Seconds buffered to resume",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "network-timeout",
        values = listOf("10", "15", "30", "60"),
        hint = "Stream timeout (s)",
        isHotApply = false,
    ),
    // Subtitles
    MpvOptionSpec(
        key = "sub-auto",
        values = listOf("fuzzy", "exact", "all", "no"),
        hint = "External sub autoload",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "slang",
        values = listOf("zh,chi,zho,en", "en,zh,chi", "ja,jpn,zh"),
        hint = "Preferred sub languages",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-scale",
        values = listOf("0.9", "1.0", "1.1", "1.2", "1.4"),
        hint = "Subtitle scale factor",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-pos",
        values = listOf("90", "95", "100"),
        hint = "Vertical sub position",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "secondary-sub-pos",
        values = listOf("0", "5", "10", "15"),
        hint = "Secondary sub position",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-ass-override",
        values = listOf("no", "yes", "force", "scale", "strip"),
        hint = "ASS style override mode",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-codepage",
        values = listOf("auto", "gb18030", "utf-8", "big5", "shift_jis"),
        hint = "Subtitle text encoding",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-color",
        values = listOf("#FFFFFFFF", "#FFFFEB3B", "#FFE0E0E0"),
        hint = "Subtitle text color",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-border-size",
        values = listOf("1.5", "2.0", "3.0", "4.0"),
        hint = "Subtitle outline width",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-back-color",
        values = listOf("#00000000", "#80000000", "#BF000000"),
        hint = "Subtitle box color",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-font",
        values = listOf("Noto Sans CJK SC", "sans-serif"),
        hint = "Default subtitle font",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "sub-fix-timing",
        values = listOf("yes", "no"),
        hint = "Fix tiny sub overlaps",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "blend-subtitles",
        values = listOf("yes", "video", "no"),
        hint = "Blend subs into frame",
        isHotApply = false,
    ),
    // Audio
    MpvOptionSpec(
        key = "alang",
        values = listOf("zh,chi,zho,en", "ja,jpn,en,zh", "en,zh"),
        hint = "Preferred audio languages",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "af",
        values = listOf("scaletempo2", "dynaudnorm", "lavfi=[dynaudnorm]"),
        hint = "Audio filter chain",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "audio-normalize-downmix",
        values = listOf("yes", "no"),
        hint = "Normalize downmix level",
        isHotApply = true,
    ),
    MpvOptionSpec(
        key = "audio-pitch-correction",
        values = listOf("yes", "no"),
        hint = "Preserve pitch on speed",
        isHotApply = false,
    ),
    MpvOptionSpec(
        key = "audio-buffer",
        values = listOf("0.1", "0.2", "0.5"),
        hint = "Audio buffer (seconds)",
        isHotApply = false,
    ),
)

private val MPV_OPTION_BY_KEY: Map<String, MpvOptionSpec> = MPV_OPTION_CATALOG.associateBy { it.key }

/**
 * Computes compact, context-aware autocomplete candidates for the line containing [cursorOffset].
 *
 * Returns an empty list on comment lines, `[profile]` headers, empty prefixes, or oversized buffers
 * (`> MAX_HIGHLIGHT_CHARS`).
 */
internal fun computeMpvCompletions(
    text: CharSequence,
    cursorOffset: Int,
    maxResults: Int = 8,
): List<MpvCompletionCandidate> {
    if (maxResults <= 0 || text.isEmpty() || text.length > MAX_HIGHLIGHT_CHARS) return emptyList()
    val safeCursor = cursorOffset.coerceIn(0, text.length)

    var lineStart = safeCursor
    while (lineStart > 0 && text[lineStart - 1] != '\n') lineStart--
    var lineEnd = safeCursor
    while (lineEnd < text.length && text[lineEnd] != '\n') lineEnd++

    var contentStart = lineStart
    while (contentStart < lineEnd && text[contentStart].isWhitespace()) contentStart++
    if (contentStart >= lineEnd) return emptyList()

    val firstChar = text[contentStart]
    if (firstChar == '#' || firstChar == '[') return emptyList()

    val eqIndex = findCharInRange(text, '=', contentStart, lineEnd)
    if (eqIndex < 0 || safeCursor <= eqIndex) {
        return computeKeyCompletions(text, contentStart, safeCursor, eqIndex, lineEnd, maxResults)
    }
    return computeValueCompletions(text, contentStart, eqIndex, safeCursor, lineEnd, maxResults)
}

private fun computeKeyCompletions(
    text: CharSequence,
    contentStart: Int,
    cursorOffset: Int,
    eqIndex: Int,
    lineEnd: Int,
    maxResults: Int,
): List<MpvCompletionCandidate> {
    var keyStart = contentStart
    if (keyStart + 1 < lineEnd && text[keyStart] == '-' && text[keyStart + 1] == '-') {
        keyStart += 2
    }
    while (keyStart < cursorOffset && text[keyStart].isWhitespace()) keyStart++
    if (cursorOffset <= keyStart) return emptyList()

    val prefix = text.subSequence(keyStart, cursorOffset).toString().lowercase(Locale.ROOT)
    if (prefix.isBlank() || prefix.any { it.isWhitespace() || it == '#' }) return emptyList()

    var replaceEnd = cursorOffset
    if (eqIndex >= 0) {
        replaceEnd = eqIndex + 1
    } else {
        while (replaceEnd < lineEnd && !text[replaceEnd].isWhitespace() && text[replaceEnd] != '#') {
            replaceEnd++
        }
    }

    val candidates = MPV_OPTION_CATALOG
        .asSequence()
        .filter { it.key !in MpvConfig.PROTECTED_KEYS }
        .filter { it.key.startsWith(prefix) }
        .sortedBy { if (it.key == prefix) 0 else 1 }
        .take(maxResults)
        .map { spec ->
            MpvCompletionCandidate(
                label = spec.key,
                insertText = "${spec.key}=",
                hint = spec.hint,
                isHotApply = spec.isHotApply,
                replaceStart = keyStart,
                replaceEnd = replaceEnd,
            )
        }
        .toList()

    // Avoid nagging once the exact key and '=' are already typed at the cursor.
    if (eqIndex >= 0 && candidates.size == 1 && candidates[0].label == prefix && cursorOffset == eqIndex) {
        return emptyList()
    }
    return candidates
}

private fun computeValueCompletions(
    text: CharSequence,
    contentStart: Int,
    eqIndex: Int,
    cursorOffset: Int,
    lineEnd: Int,
    maxResults: Int,
): List<MpvCompletionCandidate> {
    val rawKey = text.subSequence(contentStart, eqIndex).toString()
        .removePrefix("--")
        .trim()
        .lowercase(Locale.ROOT)
    val spec = MPV_OPTION_BY_KEY[rawKey] ?: return emptyList()
    if (spec.values.isEmpty()) return emptyList()

    val commentIdx = findInlineCommentOffset(text, eqIndex + 1, lineEnd)
    if (commentIdx in 0..<cursorOffset) return emptyList()
    val valueLimit = if (commentIdx >= 0) commentIdx else lineEnd

    var valStart = eqIndex + 1
    while (valStart < cursorOffset && text[valStart].isWhitespace()) valStart++

    val prefix = if (cursorOffset > valStart) {
        text.subSequence(valStart, cursorOffset).toString().lowercase(Locale.ROOT)
    } else {
        ""
    }
    var replaceEnd = cursorOffset
    while (replaceEnd < valueLimit && !text[replaceEnd].isWhitespace()) replaceEnd++

    val matches = spec.values.filter { value ->
        prefix.isEmpty() || value.lowercase(Locale.ROOT).startsWith(prefix)
    }
    if (matches.isEmpty()) return emptyList()
    if (matches.size == 1 && matches[0].equals(prefix, ignoreCase = true)) return emptyList()

    return matches
        .take(maxResults)
        .map { value ->
            MpvCompletionCandidate(
                label = value,
                insertText = value,
                hint = spec.hint,
                isHotApply = null,
                replaceStart = valStart,
                replaceEnd = replaceEnd,
            )
        }
}

/**
 * Single-pass line analyzer producing 1-based line severities for gutter indicators and
 * jump-to-line targets for the diagnostics card.
 */
internal fun analyzeMpvConfigLines(
    text: String,
    rejectedKeys: Set<String> = emptySet(),
): MpvConfigLineDiagnostics {
    if (text.isEmpty() || text.length > MAX_HIGHLIGHT_CHARS) return MpvConfigLineDiagnostics()

    val severities = linkedMapOf<Int, MpvLineSeverity>()
    val seenKeys = hashSetOf<String>()
    var firstProtectedLine: Int? = null
    var firstRejectedLine: Int? = null
    var firstSectionLine: Int? = null
    var firstRepeatedListLine: Int? = null
    var firstOverridingLine: Int? = null

    fun recordSeverity(line: Int, severity: MpvLineSeverity) {
        val current = severities[line]
        if (current == null || severity.ordinal < current.ordinal) {
            severities[line] = severity
        }
    }

    var lineNumber = 1
    var lineStart = 0
    val len = text.length
    while (lineStart <= len) {
        val newlineIdx = text.indexOf('\n', lineStart)
        val lineEnd = if (newlineIdx >= 0) newlineIdx else len
        val trimmed = text.substring(lineStart, lineEnd).trim()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                recordSeverity(lineNumber, MpvLineSeverity.WARNING)
                if (firstSectionLine == null) firstSectionLine = lineNumber
            } else {
                val clean = trimmed.removePrefix("--").trim()
                if (clean.isNotEmpty() && !clean.startsWith("=") && !clean.startsWith("#")) {
                    val eqIdx = clean.indexOf('=')
                    if (eqIdx > 0) {
                        val key = clean.substring(0, eqIdx).trim().lowercase(Locale.ROOT)
                        if (key.isNotEmpty()) {
                            val existed = !seenKeys.add(key)
                            if (key in MpvConfig.PROTECTED_KEYS) {
                                recordSeverity(lineNumber, MpvLineSeverity.ERROR)
                                if (firstProtectedLine == null) firstProtectedLine = lineNumber
                            }
                            if (key in rejectedKeys) {
                                recordSeverity(lineNumber, MpvLineSeverity.ERROR)
                                if (firstRejectedLine == null) firstRejectedLine = lineNumber
                            }
                            if (existed && LIST_OPERATOR_SUFFIXES.any { key.endsWith(it) }) {
                                recordSeverity(lineNumber, MpvLineSeverity.WARNING)
                                if (firstRepeatedListLine == null) firstRepeatedListLine = lineNumber
                            }
                            if (key in MpvConfig.UI_OVERRIDABLE_KEYS) {
                                recordSeverity(lineNumber, MpvLineSeverity.INFO)
                                if (firstOverridingLine == null) firstOverridingLine = lineNumber
                            }
                        }
                    } else {
                        val commentIdx = findInlineCommentOffset(clean, 0, clean.length)
                        val flagToken = (if (commentIdx >= 0) clean.substring(0, commentIdx) else clean)
                            .trim()
                            .lowercase(Locale.ROOT)
                        val normalizedKey = if (flagToken.startsWith("no-")) flagToken.drop(3).trim() else flagToken
                        if (normalizedKey.isNotEmpty()) {
                            seenKeys.add(normalizedKey)
                            if (normalizedKey in MpvConfig.PROTECTED_KEYS) {
                                recordSeverity(lineNumber, MpvLineSeverity.ERROR)
                                if (firstProtectedLine == null) firstProtectedLine = lineNumber
                            }
                            if (normalizedKey in rejectedKeys) {
                                recordSeverity(lineNumber, MpvLineSeverity.ERROR)
                                if (firstRejectedLine == null) firstRejectedLine = lineNumber
                            }
                            if (normalizedKey in MpvConfig.UI_OVERRIDABLE_KEYS) {
                                recordSeverity(lineNumber, MpvLineSeverity.INFO)
                                if (firstOverridingLine == null) firstOverridingLine = lineNumber
                            }
                        }
                    }
                }
            }
        }
        if (newlineIdx < 0) break
        lineStart = newlineIdx + 1
        lineNumber++
    }

    return MpvConfigLineDiagnostics(
        lineSeverities = severities,
        firstProtectedLine = firstProtectedLine,
        firstRejectedLine = firstRejectedLine,
        firstSectionLine = firstSectionLine,
        firstRepeatedListLine = firstRepeatedListLine,
        firstOverridingLine = firstOverridingLine,
    )
}

internal fun extractNormalizedActiveKey(line: CharSequence): String? {
    val trimmed = line.toString().trim()
    if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) return null
    val clean = trimmed.removePrefix("--").trim()
    if (clean.isEmpty() || clean.startsWith("=") || clean.startsWith("#")) return null
    val eqIdx = clean.indexOf('=')
    return if (eqIdx > 0) {
        clean.substring(0, eqIdx).trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
    } else {
        val commentIdx = findInlineCommentOffset(clean, 0, clean.length)
        val rawFlag = (if (commentIdx >= 0) clean.substring(0, commentIdx) else clean)
            .trim()
            .lowercase(Locale.ROOT)
        val normalized = if (rawFlag.startsWith("no-")) rawFlag.drop(3).trim() else rawFlag
        normalized.takeIf { it.isNotEmpty() }
    }
}

private fun findCharInRange(text: CharSequence, target: Char, start: Int, end: Int): Int {
    for (i in start until end) {
        if (text[i] == target) return i
    }
    return -1
}

private fun findInlineCommentOffset(text: CharSequence, start: Int, end: Int): Int {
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
