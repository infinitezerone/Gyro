package dev.gyro.core.common.subtitle

/**
 * Structured metadata extracted from a video filename or display title for
 * online subtitle search and candidate ranking.
 */
data class ParsedSubtitleMedia(
    val searchQuery: String,
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val releaseTokens: Set<String> = emptySet(),
)

/**
 * Parses video filenames / display titles into clean search queries and
 * extracts season/episode numbers plus release/codec tokens for scoring.
 */
object SubtitleQueryParser {

    private val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "rmvb", "m4v", "3gp",
    )

    private val BRACKETED_BLOCK_REGEX = Regex("""(\[[^\[\]]*]|\([^()]*\)|【[^【】]*】)""")
    private val BRACKETED_EPISODE_REGEX = Regex("""\[(\d{1,3})]""")
    private val SEASON_EPISODE_REGEX = Regex("""(?i)\bS(\d{1,2})\s*E(\d{1,3})\b""")
    private val EPISODE_TAG_REGEX = Regex("""(?i)\bEP?(\d{1,3})\b""")
    private val ANIME_DASH_EP_REGEX = Regex("""(?:^|\s)-\s*(\d{1,3})(?=\s|$|\[|\()""")
    private val CJK_EPISODE_REGEX = Regex("""第\s*(\d{1,3})\s*[集话話]""")
    private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")

    private val TECH_NOISE_REGEX = Regex(
        """(?i)\b(?:2160p|1080p|720p|480p|4k|8k|uhd|fhd|hd|web-?dl|web-?rip|blu-?ray|bd-?rip|remux|hdrip|dvdrip|x264|x265|h\.?264|h\.?265|hevc|avc|av1|10bit|8bit|ma10p|hi10p|hdr10\+?|hdr|dovi|dv|atmos|ddp(?:\d\.\d)?|dd\+?5\.1|aac|flac|dts(?:-hd)?|truehd|ac3|chs_jp|cht_jp|chs|cht|sc|tc)\b""",
    )

    private val TOKEN_SPLIT_REGEX = Regex("""[\s.\[\]()【】_,+/]+""")

    private val RELEASE_STOPWORDS = setOf(
        "the", "and", "part", "season", "episode", "vol", "movie", "ova", "sp",
        "mkv", "mp4", "avi", "ass", "srt", "vtt", "sub", "chs", "cht", "eng", "jpn",
    )

    fun stripVideoExtension(title: String): String {
        val trimmed = title.trim()
        val dot = trimmed.lastIndexOf('.')
        if (dot <= 0) return trimmed
        val ext = trimmed.substring(dot + 1).lowercase()
        return if (ext in VIDEO_EXTENSIONS) trimmed.substring(0, dot).trim() else trimmed
    }

    fun parse(rawTitle: String): ParsedSubtitleMedia {
        val base = stripVideoExtension(rawTitle)
        if (base.isBlank()) {
            return ParsedSubtitleMedia(searchQuery = "", title = "")
        }

        val releaseTokens = extractReleaseTokens(base)
        val (season, episode) = extractSeasonEpisode(base)

        // Remove bracketed release/tag blocks and normalize dots/underscores
        var cleaned = BRACKETED_BLOCK_REGEX.replace(base, " ")
        cleaned = cleaned.replace('.', ' ').replace('_', ' ')

        // Remove season/episode markers so we can re-append a canonical SxxExx / Exx
        cleaned = SEASON_EPISODE_REGEX.replace(cleaned, " ")
        cleaned = EPISODE_TAG_REGEX.replace(cleaned, " ")
        cleaned = ANIME_DASH_EP_REGEX.replace(cleaned, " ")
        cleaned = CJK_EPISODE_REGEX.replace(cleaned, " ")

        // Trim everything from the first technical noise token onward when it appears after the title
        val techMatch = TECH_NOISE_REGEX.find(cleaned)
        if (techMatch != null && techMatch.range.first > 1) {
            cleaned = cleaned.substring(0, techMatch.range.first)
        } else {
            cleaned = TECH_NOISE_REGEX.replace(cleaned, " ")
        }

        // Strip trailing release-group suffix like "-FLUX" or "-SubsPlease"
        cleaned = cleaned.replace(Regex("""\s*-[A-Za-z0-9]{2,20}\s*$"""), " ")
        // Strip standalone release year at the end of title
        cleaned = YEAR_REGEX.replace(cleaned, " ")
        cleaned = cleaned.replace(Regex("""\s*-\s*$"""), " ")
        cleaned = cleaned.replace(Regex("""\s+"""), " ").trim()

        // If everything in the filename was inside [...] brackets (e.g. [Group][Title][04][1080p]),
        // pick the best meaningful bracketed segment as the title rather than falling back to the raw string.
        val resolvedTitle = cleaned.ifBlank { extractTitleFromBrackets(base) ?: base }
        val episodeSuffix = when {
            season != null && episode != null -> "S%02dE%02d".format(season, episode)
            episode != null -> "E%02d".format(episode)
            else -> null
        }
        val searchQuery = if (episodeSuffix != null && resolvedTitle != base) {
            "$resolvedTitle $episodeSuffix"
        } else {
            resolvedTitle
        }

        return ParsedSubtitleMedia(
            searchQuery = searchQuery,
            title = resolvedTitle,
            season = season,
            episode = episode,
            releaseTokens = releaseTokens,
        )
    }

    private fun extractTitleFromBrackets(base: String): String? {
        val candidates = BRACKETED_BLOCK_REGEX.findAll(base)
            .map { it.groupValues[1].drop(1).dropLast(1).replace('.', ' ').replace('_', ' ').trim() }
            .mapNotNull { inner ->
                if (inner.isBlank() || inner.all(Char::isDigit)) return@mapNotNull null
                val withoutTech = TECH_NOISE_REGEX.replace(inner, " ")
                    .replace(Regex("""[&+/\s]+"""), " ")
                    .trim()
                if (withoutTech.isBlank() || withoutTech.all(Char::isDigit)) return@mapNotNull null
                withoutTech
            }
            .toList()
        if (candidates.isEmpty()) return null
        // Fansub filenames usually lead with [Group][Title]...; skip the first block if >= 2 title candidates remain.
        val pool = if (candidates.size >= 2) candidates.drop(1) else candidates
        return pool.maxByOrNull { it.length }
    }

    fun extractSeasonEpisode(text: String): Pair<Int?, Int?> {
        SEASON_EPISODE_REGEX.find(text)?.let { match ->
            val s = match.groupValues[1].toIntOrNull()
            val e = match.groupValues[2].toIntOrNull()
            if (s != null && e != null) return s to e
        }
        EPISODE_TAG_REGEX.find(text)?.let { match ->
            val e = match.groupValues[1].toIntOrNull()
            if (e != null) return null to e
        }
        ANIME_DASH_EP_REGEX.find(text)?.let { match ->
            val e = match.groupValues[1].toIntOrNull()
            if (e != null && e in 1..999) return null to e
        }
        BRACKETED_EPISODE_REGEX.find(text)?.let { match ->
            val e = match.groupValues[1].toIntOrNull()
            if (e != null && e in 1..999) return null to e
        }
        CJK_EPISODE_REGEX.find(text)?.let { match ->
            val e = match.groupValues[1].toIntOrNull()
            if (e != null) return null to e
        }
        return null to null
    }

    fun extractEpisodeNumber(text: String): Int? = extractSeasonEpisode(text).second

    fun extractReleaseTokens(text: String): Set<String> {
        val normalized = stripVideoExtension(text)
        if (normalized.isBlank()) return emptySet()
        val result = linkedSetOf<String>()
        for (raw in TOKEN_SPLIT_REGEX.split(normalized)) {
            val token = raw.trim('-').lowercase()
            if (isUsefulReleaseToken(token)) {
                result.add(token)
            }
            if ('-' in token) {
                val tail = token.substringAfterLast('-')
                if (isUsefulReleaseToken(tail)) {
                    result.add(tail)
                }
            }
        }
        return result
    }

    private fun isUsefulReleaseToken(token: String): Boolean =
        token.length >= 3 &&
            token !in RELEASE_STOPWORDS &&
            !YEAR_REGEX.matches(token) &&
            !token.all(Char::isDigit)
}
