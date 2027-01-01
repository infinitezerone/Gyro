package dev.gyro.core.network.danmaku

import dev.gyro.core.model.DanmakuItem
import dev.gyro.core.model.DanmakuMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class DandanCommentDto(
    val cid: Long = 0L,
    val p: String = "",
    val m: String = "",
)

@Serializable
internal data class DandanCommentResponseDto(
    val count: Int = 0,
    val comments: List<DandanCommentDto> = emptyList(),
)

/** Danmaku body parse result: explicitly separates 'parse failure (truncated/not JSON)' from 'this episode really has 0 danmaku'. */
sealed interface DanmakuParseResult {
    data class Success(
        val items: List<DanmakuItem>,
    ) : DanmakuParseResult

    data class Failure(
        val reason: String,
    ) : DanmakuParseResult
}

/** Danmaku body and episode number parser supporting Dandanplay JSON and Bilibili / local XML (`<d p="...">`). */
object DanmakuParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val XML_DANMAKU_REGEX =
        Regex("""<d\s+p="([^"]+)"[^>]*>([\s\S]*?)</d>""", RegexOption.IGNORE_CASE)

    private val EPISODE_CJK_REGEX = Regex("""第\s*(\d+(?:\.\d+)?)\s*[集话話]""")
    private val EPISODE_BRACKET_REGEX = Regex("""[\[(【]\s*(\d+(?:\.\d+)?)\s*[\])】]""")
    private val EPISODE_EN_REGEX = Regex("""(?i)\b(?:ep|e)\s*\.?\s*(\d+(?:\.\d+)?)\b""")
    private val STANDALONE_NUMBER_REGEX = Regex("""^\d+(?:\.\d+)?$""")
    private val NUMERIC_CHAR_ENTITY_REGEX = Regex("""&#(\d+);""")
    private val HEX_CHAR_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")

    fun parseDandanJsonResult(rawJson: String): DanmakuParseResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return DanmakuParseResult.Failure("Empty response body")
        if (!trimmed.startsWith("{")) {
            return DanmakuParseResult.Failure("Response is not a JSON object (length=${trimmed.length})")
        }
        if (!trimmed.endsWith("}")) {
            return DanmakuParseResult.Failure("Truncated JSON payload (length=${trimmed.length})")
        }
        val response = runCatching {
            json.decodeFromString<DandanCommentResponseDto>(trimmed)
        }.getOrElse { error ->
            return DanmakuParseResult.Failure("JSON decode failed: ${error.message ?: "unknown"}")
        }

        val items = response.comments.mapNotNull { comment ->
            val text = comment.m.trim()
            if (text.isEmpty()) return@mapNotNull null
            val parts = comment.p.split(',')
            val timeSec = parts.firstOrNull()?.toFloatOrNull() ?: return@mapNotNull null
            if (!timeSec.isFinite() || timeSec < 0f) return@mapNotNull null
            val modeCode = parts.getOrNull(1)?.toIntOrNull() ?: 1
            val colorCode = parts.getOrNull(2)?.toIntOrNull() ?: 0xFFFFFF
            DanmakuItem(
                timeMs = (timeSec * 1000f).toLong(),
                text = text,
                color = colorCode,
                mode = modeFromCode(modeCode),
            )
        }.sortedBy { it.timeMs }

        return DanmakuParseResult.Success(items)
    }

    fun parseDandanJson(rawJson: String): List<DanmakuItem> =
        (parseDandanJsonResult(rawJson) as? DanmakuParseResult.Success)?.items ?: emptyList()

    fun parseXml(xml: String): List<DanmakuItem> {
        if (!xml.contains("<d ", ignoreCase = true)) return emptyList()
        return XML_DANMAKU_REGEX.findAll(xml).mapNotNull { match ->
            val p = match.groupValues[1]
            val text = unescapeXmlEntities(match.groupValues[2]).trim()
            if (text.isEmpty()) return@mapNotNull null
            val parts = p.split(',')
            val timeSec = parts.firstOrNull()?.toFloatOrNull() ?: return@mapNotNull null
            if (!timeSec.isFinite() || timeSec < 0f) return@mapNotNull null
            val modeCode = parts.getOrNull(1)?.toIntOrNull() ?: 1
            val colorCode = parts.getOrNull(3)?.toIntOrNull() ?: 0xFFFFFF
            DanmakuItem(
                timeMs = (timeSec * 1000f).toLong(),
                text = text,
                color = colorCode,
                mode = modeFromCode(modeCode),
            )
        }.sortedBy { it.timeMs }.toList()
    }

    /** Extracts the episode number from a Dandanplay episode title (e.g. an 'Episode 04 title' style title, `"[12]"`, `"EP03"`). */
    fun episodeNumberFromLabel(label: String): Float? {
        val text = label.trim()
        if (text.isEmpty()) return null
        EPISODE_CJK_REGEX.find(text)?.groupValues?.get(1)?.toFloatOrNull()?.let { return it }
        EPISODE_BRACKET_REGEX.find(text)?.groupValues?.get(1)?.toFloatOrNull()?.let { return it }
        EPISODE_EN_REGEX.find(text)?.groupValues?.get(1)?.toFloatOrNull()?.let { return it }
        if (STANDALONE_NUMBER_REGEX.matches(text)) {
            return text.toFloatOrNull()?.takeIf { it > 0f && it <= 9999f }
        }
        return null
    }

    private fun modeFromCode(code: Int): DanmakuMode = when (code) {
        4 -> DanmakuMode.BOTTOM
        5 -> DanmakuMode.TOP
        else -> DanmakuMode.SCROLL
    }

    private fun unescapeXmlEntities(raw: String): String {
        if ('&' !in raw) return raw
        var result = raw
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        result = NUMERIC_CHAR_ENTITY_REGEX.replace(result) { match ->
            val code = match.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                match.value
            }
        }
        result = HEX_CHAR_ENTITY_REGEX.replace(result) { match ->
            val code = match.groupValues[1].toIntOrNull(16)
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                match.value
            }
        }
        return result.replace("&amp;", "&")
    }
}
