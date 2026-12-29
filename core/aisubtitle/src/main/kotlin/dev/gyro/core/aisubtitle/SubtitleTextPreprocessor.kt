package dev.gyro.core.aisubtitle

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
    private val cjkSentenceTerminators = setOf('。', '！', '？')
    private val cjkTrailingPunctuation = charArrayOf('。', '！', '？', '、')
    private val cjkConnectingPunctuation = setOf(
        '。',
        '、',
        '！',
        '？',
        '…',
        '・',
        'ー',
        '「',
        '」',
        '『',
        '』',
        '（',
        '）',
        '【',
        '】',
        '〜',
    )

    fun sanitizeOriginal(raw: String): String {
        val cleaned = raw
            .replace(specialTokenRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
        val normalized = cleaned.ifEmpty { raw.trim() }
        return trimTrailingEcho(normalizeCjkTokenSpacing(normalized))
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

    /**
     * 日文/中文模型偶尔会按 token 输出“こ ん に ち は”。只移除相邻 CJK 字符与
     * CJK 标点之间的空白，英文单词间空格和“2026 年”这类混合内容保持原样。
     */
    private fun normalizeCjkTokenSpacing(text: String): String {
        if (' ' !in text) return text
        val out = StringBuilder(text.length)
        var index = 0
        var pendingSpace = false
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            index += Character.charCount(codePoint)
            if (Character.isWhitespace(codePoint)) {
                pendingSpace = true
                continue
            }
            if (pendingSpace && out.isNotEmpty()) {
                val previous = out.codePointBefore(out.length)
                if (!isCjkSpacingCharacter(previous) || !isCjkSpacingCharacter(codePoint)) {
                    out.append(' ')
                }
            }
            out.appendCodePoint(codePoint)
            pendingSpace = false
        }
        return out.toString()
    }

    /**
     * 仅裁剪明显不完整的句末回声。例如“音声認識が動いています。音声認識”会裁成
     * 前一句；完整重复句以及“今日は…。今日は暑い日で”这种继续发展内容都会保留。
     */
    private fun trimTrailingEcho(text: String): String {
        val boundary = text.indexOfLast { it in cjkSentenceTerminators }
        if (boundary < 0 || boundary == text.lastIndex) return text
        val tail = text.substring(boundary + 1).trim()
        if (tail.isEmpty() || tail.any { it in cjkSentenceTerminators }) return text

        val beforeBoundary = text.substring(0, boundary).trimEnd()
        val sentenceStart = beforeBoundary.indexOfLast { it in cjkSentenceTerminators } + 1
        val previousSentence = beforeBoundary.substring(sentenceStart)
            .trim()
            .trimEnd(*cjkTrailingPunctuation)
        if (
            previousSentence.isNotEmpty() &&
            tail.length < previousSentence.length &&
            previousSentence.startsWith(tail)
        ) {
            return text.substring(0, boundary + 1).trimEnd()
        }
        return text
    }

    private fun isCjkSpacingCharacter(codePoint: Int): Boolean {
        if (codePoint.toChar() in cjkConnectingPunctuation) return true
        return when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA -> true
            else -> false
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
        mediaTitle: String? = null,
        glossary: Map<String, String> = emptyMap(),
    ): List<LiveSubtitleCue> {
        if (cues.isEmpty()) return cues
        val indices = cues.indices.filter { isTranslatable(cues[it].originalText) }
        if (indices.isEmpty()) return cues
        val request = indices.map { index ->
            val cue = cues[index]
            cue.copy(originalText = sanitizeOriginal(cue.originalText), translatedText = null)
        }
        val translated = translator.translate(
            cues = request,
            contextHistory = contextHistory,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle,
            glossary = glossary,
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
