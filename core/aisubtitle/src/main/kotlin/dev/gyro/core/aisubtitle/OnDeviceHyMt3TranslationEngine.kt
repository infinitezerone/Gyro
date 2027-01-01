package dev.gyro.core.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.engine.api.OnDeviceTranslationRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * On-device offline translation engine based on Hy-MT3-1.8B 2bit GGUF (Q2_0C).
 * Single sentences and small batches use the Chinese translation prompt recommended by the model card, enriched with the media title and recent cues
 * to keep names, proper nouns and tone stable.
 */
class OnDeviceHyMt3TranslationEngine(
    private val runtime: OnDeviceTranslationRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val settingsProvider: () -> AiSubtitleSettings,
    private val onLog: (String) -> Unit = {},
) : SubtitleTranslationEngine {

    override val id: String = "on-device-hy-mt3-2bit"
    override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL

    override fun cancel() {
        runtime?.cancel()
    }

    @Volatile
    private var rollingContextPrimed: Boolean = false

    override fun resetSession() {
        rollingContextPrimed = false
        runtime?.resetSession()
    }

    override fun isAvailable(): Boolean {
        if (runtime == null || !runtime.isAvailable()) return false
        return modelManager?.resolveInstalledTranslationModel(OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT) != null
    }

    override suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
    ): List<LiveSubtitleCue> {
        val settings = settingsProvider().sanitized()
        val modelFile = modelManager?.resolveInstalledTranslationModel(
            OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
        ) ?: return cues
        val activeRuntime = runtime ?: return cues

        val indices = cues.indices.filter { SubtitleTextPreprocessor.isTranslatable(cues[it].originalText) }
        if (indices.isEmpty()) return cues
        val request = indices.map { index ->
            val cue = cues[index]
            cue.copy(originalText = SubtitleTextPreprocessor.sanitizeOriginal(cue.originalText), translatedText = null)
        }
        val targetName = HyMt3Languages.chineseNameFor(targetLanguage)
        val background = HyMt3PromptBuilder.buildBackground(
            contextHistory = contextHistory.takeLast(settings.contextWindowLines.coerceIn(0, 2)),
        )

        val coroutineContext = currentCoroutineContext()
        coroutineContext.ensureActive()
        val startedNs = System.nanoTime()
        return try {
            val outputs = requestOutputs(activeRuntime, modelFile, request, targetName, background)
            coroutineContext.ensureActive()
            onLog("local translation finished: ${outputs.count { it.value.isNotBlank() }}/${request.size} cues in ${(System.nanoTime() - startedNs) / 1_000_000}ms")
            mergeTranslations(cues, indices, outputs)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            onLog("local translation failed: ${t.diagnosticName()}")
            cues
        }
    }

    // The caller (LiveSubtitleOrchestrator) runs translation on an IO worker thread; the JNI generation blocks on this thread.
    private suspend fun requestOutputs(
        activeRuntime: OnDeviceTranslationRuntime,
        modelFile: java.io.File,
        request: List<LiveSubtitleCue>,
        targetName: String,
        background: String,
    ): Map<Int, String> =
        if (request.size == 1 && activeRuntime.supportsRollingSession()) {
            // Rolling KV keeps prior turns as implicit context; only the first turn after a
            // reset needs cached history as a one-off background block to stay KV-cache friendly.
            val bootstrapBackground = if (rollingContextPrimed) null else background
            val raw = activeRuntime.generateTurn(
                modelPath = modelFile.absolutePath,
                systemPrompt = HyMt3PromptBuilder.buildRollingSystemPrompt(targetName),
                userTurn = HyMt3PromptBuilder.buildRollingUserTurn(
                    sourceText = request.first().originalText,
                    background = bootstrapBackground,
                ),
                maxTokens = maxTokensFor(request.first().originalText),
            )
            rollingContextPrimed = true
            mapOf(0 to HyMt3PromptBuilder.cleanOutput(raw))
        } else if (request.size == 1) {
            val prompt = HyMt3PromptBuilder.buildSingle(
                sourceText = request.first().originalText,
                targetLanguage = targetName,
                background = background,
            )
            val raw = activeRuntime.generate(
                modelPath = modelFile.absolutePath,
                prompt = prompt,
                maxTokens = maxTokensFor(request.first().originalText),
            )
            mapOf(0 to HyMt3PromptBuilder.cleanOutput(raw))
        } else {
            requestBatchOutputs(activeRuntime, modelFile, request, targetName, background)
        }

    private suspend fun requestBatchOutputs(
        activeRuntime: OnDeviceTranslationRuntime,
        modelFile: java.io.File,
        request: List<LiveSubtitleCue>,
        targetName: String,
        background: String,
    ): Map<Int, String> {
        val prompt = HyMt3PromptBuilder.buildBatch(
            cues = request,
            targetLanguage = targetName,
            background = background,
        )
        val raw = activeRuntime.generate(
            modelPath = modelFile.absolutePath,
            prompt = prompt,
            maxTokens = maxTokensForBatch(request),
        )
        val results = HyMt3PromptBuilder.parseBatch(raw, request.size).toMutableMap()
        // Publish partial results immediately. If the batch format is unusable, translate the
        // first line so repeated batch failures still make progress.
        if (results.isEmpty()) {
            val cue = request.first()
            currentCoroutineContext().ensureActive()
            try {
                val singlePrompt = HyMt3PromptBuilder.buildSingle(
                    sourceText = cue.originalText,
                    targetLanguage = targetName,
                    background = background,
                )
                val singleRaw = activeRuntime.generate(
                    modelPath = modelFile.absolutePath,
                    prompt = singlePrompt,
                    maxTokens = maxTokensFor(cue.originalText),
                )
                val cleaned = HyMt3PromptBuilder.cleanOutput(singleRaw)
                if (cleaned.isNotEmpty()) results[0] = cleaned
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onLog("local translation line 0 failed: ${t.diagnosticName()}")
            }
        }
        return results
    }

    private fun mergeTranslations(
        cues: List<LiveSubtitleCue>,
        indices: List<Int>,
        outputs: Map<Int, String>,
    ): List<LiveSubtitleCue> {
        val result = cues.toMutableList()
        indices.forEachIndexed { position, originalIndex ->
            val cleaned = outputs[position]
                ?.let(SubtitleTextPreprocessor::cleanTranslation)
                ?.takeIf { it.isNotEmpty() }
            result[originalIndex] = cues[originalIndex].copy(translatedText = cleaned)
        }
        return result
    }

    internal fun maxTokensFor(text: String): Int =
        ((text.length * 1.4).toInt() + 12).coerceIn(12, 128)

    private fun maxTokensForBatch(cues: List<LiveSubtitleCue>): Int =
        (cues.sumOf { it.originalText.length } * 2 + 48).coerceIn(48, 512)
}

internal object HyMt3Languages {
    private val chineseNames = mapOf(
        "zh" to "中文",
        "zh-cn" to "中文",
        "zh-hans" to "中文",
        "zh-sg" to "中文",
        "zh-tw" to "繁体中文",
        "zh-hant" to "繁体中文",
        "zh-hk" to "繁体中文",
        "ja" to "日语",
        "ja-jp" to "日语",
        "en" to "英语",
        "en-us" to "英语",
        "en-gb" to "英语",
        "ko" to "韩语",
        "ko-kr" to "韩语",
        "fr" to "法语",
        "de" to "德语",
        "es" to "西班牙语",
        "ru" to "俄语",
        "pt" to "葡萄牙语",
        "it" to "意大利语",
        "ar" to "阿拉伯语",
        "th" to "泰语",
        "vi" to "越南语",
        "id" to "印尼语",
        "ms" to "马来语",
        "hi" to "印地语",
        "tr" to "土耳其语",
        "nl" to "荷兰语",
        "pl" to "波兰语",
        "uk" to "乌克兰语",
        "sv" to "瑞典语",
        "da" to "丹麦语",
        "fi" to "芬兰语",
        "no" to "挪威语",
        "nb" to "挪威语",
        "nn" to "挪威语",
        "cs" to "捷克语",
        "el" to "希腊语",
        "he" to "希伯来语",
        "hu" to "匈牙利语",
        "ro" to "罗马尼亚语",
        "bg" to "保加利亚语",
        "fa" to "波斯语",
        "bn" to "孟加拉语",
        "ta" to "泰米尔语",
        "te" to "泰卢固语",
        "mr" to "马拉地语",
        "gu" to "古吉拉特语",
        "ur" to "乌尔都语",
        "yue" to "粤语",
        "bo" to "藏语",
        "mn" to "蒙古语",
        "kk" to "哈萨克语",
        "ug" to "维吾尔语",
        "my" to "缅甸语",
        "km" to "高棉语",
        "lo" to "老挝语",
        "si" to "僧伽罗语",
        "ne" to "尼泊尔语",
        "tl" to "菲律宾语",
        "jv" to "爪哇语",
        "su" to "巽他语",
        "ceb" to "宿务语",
        "war" to "瓦瑞语",
        "eo" to "世界语",
        "sa" to "梵语",
        "sq" to "阿尔巴尼亚语",
        "hy" to "亚美尼亚语",
        "az" to "阿塞拜疆语",
        "eu" to "巴斯克语",
        "be" to "白俄罗斯语",
        "bs" to "波斯尼亚语",
        "ca" to "加泰罗尼亚语",
        "cy" to "威尔士语",
        "et" to "爱沙尼亚语",
        "gl" to "加利西亚语",
        "ht" to "海地克里奥尔语",
        "is" to "冰岛语",
        "ka" to "格鲁吉亚语",
        "ky" to "吉尔吉斯语",
        "lb" to "卢森堡语",
        "lt" to "立陶宛语",
        "lv" to "拉脱维亚语",
        "mg" to "马尔加什语",
        "mk" to "马其顿语",
        "ml" to "马拉雅拉姆语",
        "mt" to "马耳他语",
        "or" to "奥里亚语",
        "pa" to "旁遮普语",
        "ps" to "普什图语",
        "sd" to "信德语",
        "sk" to "斯洛伐克语",
        "sl" to "斯洛文尼亚语",
        "so" to "索马里语",
        "sr" to "塞尔维亚语",
        "sw" to "斯瓦希里语",
        "tg" to "塔吉克语",
        "tk" to "土库曼语",
        "tt" to "鞑靼语",
        "uz" to "乌兹别克语",
        "af" to "南非荷兰语",
        "am" to "阿姆哈拉语",
        "as" to "阿萨姆语",
        "ba" to "巴什基尔语",
    )

    fun chineseNameFor(code: String): String {
        val normalized = code.trim().lowercase().replace('_', '-')
        if (normalized.isEmpty()) return "中文"
        return chineseNames[normalized]
            ?: chineseNames[normalized.substringBefore('-')]
            ?: code.trim()
    }
}

internal object HyMt3PromptBuilder {
    private const val BOS = "<｜hy_begin▁of▁sentence｜>"
    private const val USER = "<｜hy_User｜>"
    private const val ASSISTANT = "<｜hy_Assistant｜>"
    private const val MAX_BACKGROUND_CHARS = 240
    private const val MAX_HISTORY_TEXT_CHARS = 64
    private val codeFenceRegex = Regex("""^```[a-zA-Z0-9_-]*\s*|\s*```$""")
    private val prefixRegex = Regex(
        """^(?:译文|翻译|翻译结果|translation|translated(?:\s+text)?)\s*[:：]\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val numberedLineRegex = Regex("""^\s*\[?(\d+)\]?\s*[.:、)\-]\s*(.+?)\s*$""")
    private val wrappingQuoteChars = charArrayOf('"', '\'', '“', '”', '「', '」', '『', '』')

    fun buildBackground(contextHistory: List<LiveSubtitleCue>): String {
        val parts = mutableListOf<String>()
        val lines = contextHistory.asReversed().filter { it.originalText.isNotBlank() }.map { cue ->
            val original = cue.originalText.trim().take(MAX_HISTORY_TEXT_CHARS)
            val translated = cue.translatedText?.trim()?.take(MAX_HISTORY_TEXT_CHARS)?.takeIf { it.isNotEmpty() }
            if (translated != null) {
                "原文：$original\n译文：$translated"
            } else {
                "原文：$original"
            }
        }
        val selected = mutableListOf<String>()
        var used = parts.sumOf { it.length + 1 } + "前文台词：\n".length
        for (line in lines) {
            if (used + line.length + 1 > MAX_BACKGROUND_CHARS) break
            selected.add(line)
            used += line.length + 1
        }
        if (selected.isNotEmpty()) parts += "前文台词：\n" + selected.asReversed().joinToString("\n")
        return parts.joinToString("\n")
    }

    fun buildRollingSystemPrompt(targetLanguage: String): String {
        val demoOutput = when (targetLanguage) {
            "繁体中文" -> "你好。"
            "英语" -> "Hello."
            else -> "你好。"
        }
        return "$BOS${USER}将以下文本翻译为$targetLanguage，注意只需要输出翻译后的结果，不要额外解释：\n\nこんにちは${ASSISTANT}$demoOutput<｜hy_place▁holder▁no▁2｜>"
    }

    fun buildRollingUserTurn(sourceText: String, background: String? = null): String {
        val body = if (background.isNullOrBlank()) {
            sourceText
        } else {
            "*【前文参考，仅用于保持人称与术语一致，不要翻译】*\n$background\n\n*【待翻译文本】*\n$sourceText"
        }
        return "$USER$body$ASSISTANT"
    }

    fun buildSingle(sourceText: String, targetLanguage: String, background: String?): String {
        val body = if (background.isNullOrBlank()) {
            "将以下文本翻译为$targetLanguage，注意只需要输出翻译后的结果，不要额外解释：\n\n$sourceText"
        } else {
            "请结合背景信息将以下文本翻译为$targetLanguage，注意只需要输出翻译后的结果，不要额外解释。\n\n*【背景信息】*\n$background\n\n*【待翻译文本】*\n$sourceText"
        }
        return "$BOS$USER$body$ASSISTANT"
    }

    fun buildBatch(cues: List<LiveSubtitleCue>, targetLanguage: String, background: String?): String {
        val lines = cues.mapIndexed { index, cue -> "${index + 1}. ${cue.originalText.trim()}" }.joinToString("\n")
        val bg = if (background.isNullOrBlank()) "" else "*【背景信息】*\n$background\n\n"
        val body = "将以下文本逐条翻译为$targetLanguage，必须严格按「编号. 译文」逐行输出，保持编号和行数一致，只输出译文，不要额外解释。\n\n$bg$lines"
        return "$BOS$USER$body$ASSISTANT"
    }

    fun cleanOutput(raw: String): String {
        var text = raw
            .replace("<｜hy_place▁holder▁no▁2｜>", "")
            .replace("<｜hy_place▁holder▁no▁8｜>", "")
            .replace(BOS, "")
            .replace(USER, "")
            .replace(ASSISTANT, "")
            .trim()
        if (text.isEmpty()) return ""
        text = text.replace(codeFenceRegex, "").trim()
        text = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        text = text.replace(prefixRegex, "").trim()
        text = text.trim(*wrappingQuoteChars).trim()
        return text
    }

    fun parseBatch(raw: String, expectedCount: Int): Map<Int, String> {
        if (expectedCount <= 0) return emptyMap()
        val cleaned = cleanOutput(raw)
        if (cleaned.isEmpty()) return emptyMap()
        val result = linkedMapOf<Int, String>()
        for (line in cleaned.lineSequence()) {
            val match = numberedLineRegex.matchEntire(line) ?: continue
            val number = match.groupValues[1].toIntOrNull() ?: continue
            if (number !in 1..expectedCount) continue
            val text = match.groupValues[2]
                .trim()
                .trim(*wrappingQuoteChars)
                .trim()
            if (text.isNotEmpty()) result[number - 1] = text
        }
        if (result.size >= expectedCount) return result
        val lines = cleaned.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (result.isEmpty() && lines.size == expectedCount) {
            lines.forEachIndexed { index, line ->
                val text = line
                    .replace(numberedLineRegex, "\$2")
                    .trim()
                    .trim(*wrappingQuoteChars)
                    .trim()
                if (text.isNotEmpty()) result[index] = text
            }
        }
        return result
    }
}
