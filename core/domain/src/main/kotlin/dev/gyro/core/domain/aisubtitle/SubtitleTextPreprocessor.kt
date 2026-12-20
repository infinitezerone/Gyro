package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue

/**
 * AI 字幕翻译前置/后置文本处理：
 * - 清理 ASR 原文中的模型特殊 token、多余空白与纯音效/标点片段；
 * - 统一送入翻译引擎的文本形态，保留原始时间轴；
 * - 清洗翻译模型输出中的前缀、引号、代码块与多余换行。
 */
internal object SubtitleTextPreprocessor {
    private val whitespaceRegex = Regex("\\s+")
    private val specialTokenRegex = Regex("""<\|[^|>]{1,64}\|>""")
    private val soundTagOnlyRegex = Regex(
        """^(?:[♪♫♬♩\s]|\[[^\]]{1,24}\]|\([^)]{1,24}\)|（[^）]{1,24}）|【[^】]{1,24}】)+$""",
    )
    private val punctuationOnlyRegex = Regex("""^[\p{P}\p{S}\s]+$""")
    private val translationPrefixRegex = Regex(
        """^(?:译文|翻译|翻译结果|translation|translated(?:\s+text)?)\s*[:：]\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val codeFenceRegex = Regex("""^```[a-zA-Z0-9_-]*\s*|\s*```$""")
    private val wrappingQuoteChars = charArrayOf('"', '\'', '“', '”', '「', '」', '『', '』')

    fun sanitizeOriginal(raw: String): String {
        val cleaned = raw
            .replace(specialTokenRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    fun isTranslatable(raw: String): Boolean {
        val cleaned = sanitizeOriginal(raw)
        if (cleaned.isEmpty()) return false
        if (soundTagOnlyRegex.matches(cleaned)) return false
        if (punctuationOnlyRegex.matches(cleaned)) return false
        return true
    }

    fun prepareForTranslation(cues: List<LiveSubtitleCue>): List<LiveSubtitleCue> {
        if (cues.isEmpty()) return cues
        return cues.map { cue ->
            val cleaned = sanitizeOriginal(cue.originalText)
            cue.copy(originalText = cleaned)
        }
    }

    fun cleanTranslation(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""
        text = text.replace(codeFenceRegex, "").trim()
        text = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        text = text.replace(translationPrefixRegex, "").trim()
        text = text.trim(*wrappingQuoteChars).trim()
        return text.replace(whitespaceRegex, " ").trim()
    }

    /**
     * 只把可翻译的台词送入翻译引擎，再按原始索引合并回完整时间轴，
     * 避免纯音效/纯标点片段触发无意义请求或打乱批量映射。
     */
    suspend fun translateCues(
        translator: SubtitleTranslationEngine,
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
    ): List<LiveSubtitleCue> {
        if (cues.isEmpty()) return cues
        val indices = cues.indices.filter { isTranslatable(cues[it].originalText) }
        if (indices.isEmpty()) return cues
        val request = indices.map { index ->
            val cue = cues[index]
            cue.copy(originalText = sanitizeOriginal(cue.originalText), translatedText = null)
        }
        val translated = translator.translateWithContext(
            cues = request,
            contextHistory = contextHistory,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle?.trim()?.takeIf { it.isNotEmpty() },
        )
        val result = cues.toMutableList()
        indices.forEachIndexed { position, originalIndex ->
            val item = translated.getOrNull(position) ?: return@forEachIndexed
            val cleaned = item.translatedText?.let(::cleanTranslation)?.takeIf { it.isNotEmpty() }
            result[originalIndex] = cues[originalIndex].copy(translatedText = cleaned)
        }
        return result
    }
}
