package dev.gyro.feature.player.component.sheet.common

import dev.gyro.engine.model.EditionInfo
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Formatted representation of an `mpv` container/playlist edition (`edition-list`)
 * for compact HUD pills and radio-list rows.
 */
internal data class EditionDisplayInfo(
    val edition: EditionInfo,
    val shortLabel: String,
    val primaryLabel: String,
    val subtitle: String?,
    val sortResolution: Int,
    val sortBitrateKbps: Double,
)

private val DIMENSIONS_REGEX = Regex("""\b(\d{3,4})x(\d{3,4})\b""", RegexOption.IGNORE_CASE)
private val STANDALONE_P_REGEX = Regex("""\b(\d{3,4})[pP]\b""")
private val FOUR_K_REGEX = Regex("""\b4[kK]\b""")
private val FPS_REGEX = Regex("""(\d+(?:\.\d+)?)\s*fps\b""", RegexOption.IGNORE_CASE)
private val BITRATE_REGEX = Regex("""Bitrate:\s*(\d+(?:\.\d+)?)\s*(Mbps|kbps)\b""", RegexOption.IGNORE_CASE)
private val PAREN_BLOCK_REGEX = Regex("""\([^)]*\)""")
private val LEADING_BITRATE_REGEX = Regex("""^\s*Bitrate:\s*\d+(?:\.\d+)?\s*(?:Mbps|kbps)\b""", RegexOption.IGNORE_CASE)

private val VIDEO_CODEC_PATTERNS: List<Pair<Regex, String>> = listOf(
    Regex("""\b(?:h264|avc1?)\b""", RegexOption.IGNORE_CASE) to "H.264",
    Regex("""\b(?:hevc|h265|hev1|hvc1)\b""", RegexOption.IGNORE_CASE) to "HEVC",
    Regex("""\b(?:av1|av01)\b""", RegexOption.IGNORE_CASE) to "AV1",
    Regex("""\bvp9\b""", RegexOption.IGNORE_CASE) to "VP9",
    Regex("""\bvp8\b""", RegexOption.IGNORE_CASE) to "VP8",
    Regex("""\bmpeg2video\b""", RegexOption.IGNORE_CASE) to "MPEG-2",
)

private data class ParsedBitrate(
    val sortKbps: Double,
    val fullText: String?,
    val compactText: String?,
)

private data class ResolvedEditionLabels(
    val primaryLabel: String,
    val shortLabel: String,
    val subtitle: String?,
)

internal fun formatEditionDisplay(edition: EditionInfo): EditionDisplayInfo {
    val rawTitle = edition.title.trim()
    val (sortResolution, baseResLabel) = parseResolution(rawTitle)
    val roundedFps = parseRoundedFps(rawTitle)
    val resolutionWithFps = baseResLabel?.let { label ->
        if (roundedFps != null && roundedFps >= 48) "$label$roundedFps" else label
    }
    val fpsText = roundedFps?.let { "$it fps" }
    val bitrate = parseBitrateInfo(rawTitle)
    val codecText = parseVideoCodec(rawTitle)
    val customPrefix = rawTitle
        .replace(LEADING_BITRATE_REGEX, "")
        .replace(PAREN_BLOCK_REGEX, "")
        .trim()

    val labels = resolveEditionLabels(
        rawTitle = rawTitle,
        customPrefix = customPrefix,
        resolutionWithFps = resolutionWithFps,
        bitrate = bitrate,
        codecText = codecText,
        fpsText = fpsText,
    )

    return EditionDisplayInfo(
        edition = edition,
        shortLabel = labels.shortLabel,
        primaryLabel = labels.primaryLabel,
        subtitle = labels.subtitle,
        sortResolution = sortResolution,
        sortBitrateKbps = bitrate.sortKbps,
    )
}

private fun parseRoundedFps(rawTitle: String): Int? =
    FPS_REGEX.find(rawTitle)
        ?.groupValues
        ?.getOrNull(1)
        ?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0.0 }
        ?.roundToInt()

private fun parseBitrateInfo(rawTitle: String): ParsedBitrate {
    val match = BITRATE_REGEX.find(rawTitle)
    val value = match?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        ?: return ParsedBitrate(0.0, null, null)
    val unit = match.groupValues.getOrNull(2)?.lowercase(Locale.US)
    val formatted = formatTrimmedNumber(value)
    return when (unit) {
        "mbps" -> ParsedBitrate(value * 1000.0, "$formatted Mbps", "${formatted}M")
        "kbps" -> ParsedBitrate(value, "$formatted kbps", "${formatted}K")
        else -> ParsedBitrate(0.0, null, null)
    }
}

private fun resolveEditionLabels(
    rawTitle: String,
    customPrefix: String,
    resolutionWithFps: String?,
    bitrate: ParsedBitrate,
    codecText: String?,
    fpsText: String?,
): ResolvedEditionLabels = when {
    customPrefix.isNotEmpty() && resolutionWithFps != null -> ResolvedEditionLabels(
        primaryLabel = customPrefix,
        shortLabel = resolutionWithFps,
        subtitle = listOfNotNull(resolutionWithFps, bitrate.fullText, codecText, fpsText)
            .joinToString(" · ")
            .ifBlank { null },
    )
    resolutionWithFps != null -> ResolvedEditionLabels(
        primaryLabel = resolutionWithFps,
        shortLabel = resolutionWithFps,
        subtitle = listOfNotNull(bitrate.fullText, codecText, fpsText)
            .joinToString(" · ")
            .ifBlank { null },
    )
    bitrate.fullText != null && bitrate.compactText != null -> ResolvedEditionLabels(
        primaryLabel = bitrate.fullText,
        shortLabel = bitrate.compactText,
        subtitle = listOfNotNull(codecText, fpsText)
            .joinToString(" · ")
            .ifBlank { null },
    )
    else -> {
        val primary = customPrefix.ifBlank { rawTitle }
        ResolvedEditionLabels(
            primaryLabel = primary,
            shortLabel = primary.take(8),
            subtitle = listOfNotNull(codecText, fpsText)
                .joinToString(" · ")
                .ifBlank { null },
        )
    }
}

internal fun sortEditionsForDisplay(editions: List<EditionInfo>): List<EditionDisplayInfo> {
    val formatted = editions.map(::formatEditionDisplay)
    val hasQualityMetadata = formatted.any { it.sortResolution > 0 || it.sortBitrateKbps > 0.0 }
    return if (hasQualityMetadata) {
        formatted.sortedWith(
            compareByDescending<EditionDisplayInfo> { it.sortResolution }
                .thenByDescending { it.sortBitrateKbps }
        )
    } else {
        formatted
    }
}

internal fun currentEditionShortLabel(editions: List<EditionInfo>): String? {
    if (editions.size <= 1) return null
    val active = editions.firstOrNull { it.isSelected } ?: editions.first()
    return formatEditionDisplay(active).shortLabel
}

private fun parseResolution(rawTitle: String): Pair<Int, String?> {
    val dimMatch = DIMENSIONS_REGEX.find(rawTitle)
    if (dimMatch != null) {
        val w = dimMatch.groupValues[1].toIntOrNull() ?: 0
        val h = dimMatch.groupValues[2].toIntOrNull() ?: 0
        val shortEdge = min(w, h)
        if (shortEdge > 0) return mapResolutionLabel(shortEdge)
    }

    val pMatch = STANDALONE_P_REGEX.find(rawTitle)
    if (pMatch != null) {
        val pVal = pMatch.groupValues[1].toIntOrNull() ?: 0
        if (pVal > 0) return mapResolutionLabel(pVal)
    }

    if (FOUR_K_REGEX.containsMatchIn(rawTitle)) {
        return 2160 to "4K"
    }

    return 0 to null
}

private fun mapResolutionLabel(shortEdge: Int): Pair<Int, String> = when {
    shortEdge >= 2160 -> 2160 to "4K"
    shortEdge >= 1440 -> 1440 to "2K"
    else -> shortEdge to "${shortEdge}P"
}

private fun parseVideoCodec(rawTitle: String): String? {
    val parenContents = PAREN_BLOCK_REGEX.findAll(rawTitle).map { it.value }
    for (block in parenContents) {
        for ((pattern, displayName) in VIDEO_CODEC_PATTERNS) {
            if (pattern.containsMatchIn(block)) return displayName
        }
    }
    return null
}

private fun formatTrimmedNumber(value: Double): String {
    val formatted = String.format(Locale.US, "%.2f", value)
    return formatted.trimEnd('0').trimEnd('.')
}
