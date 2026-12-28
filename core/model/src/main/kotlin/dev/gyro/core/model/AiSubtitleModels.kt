package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * 语音识别 / 翻译引擎所属的运行后端类型。
 * 上层编排仅依赖契约接口，通过此枚举区分能力展示与设置提示。
 */
@Serializable
enum class AiSubtitleBackendKind {
    CLOUD_OPENAI_COMPATIBLE,
    ON_DEVICE_LOCAL,
}

/**
 * 送入 VAD / ASR 流水线的原始单声道 PCM16 音频切片（带精确媒体时间区间）。
 */
data class AudioPcmSegment(
    val startMs: Long,
    val endMs: Long,
    val sampleRateHz: Int = 16_000,
    val channels: Int = 1,
    val pcm16: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioPcmSegment) return false
        return startMs == other.startMs &&
            endMs == other.endMs &&
            sampleRateHz == other.sampleRateHz &&
            channels == other.channels &&
            pcm16.contentEquals(other.pcm16)
    }

    override fun hashCode(): Int {
        var result = startMs.hashCode()
        result = 31 * result + endMs.hashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + channels
        result = 31 * result + pcm16.contentHashCode()
        return result
    }
}

/**
 * AI 实时字幕的一条时间轴语句；支持原文、译文与未定稿流式态。
 */
data class LiveSubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String? = null,
    val isProvisional: Boolean = false,
)

/**
 * 超前解码与实时字幕流水线配置。
 */
data class AiSubtitleConfig(
    val sourceLanguage: String = "auto",
    val targetLanguage: String? = null,
    val lookaheadWindowMs: Long = 25_000L,
    val chunkDurationMs: Long = 15_000L,
    val contextWindowLines: Int = 2,
)

/**
 * 持久化在 DataStore 中的 AI 实时字幕配置。
 */
@Serializable
data class AiSubtitleSettings(
    val enabled: Boolean = false,
    val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
    val asrBaseUrl: String = DEFAULT_OPENAI_BASE_URL,
    val asrApiKey: String = "",
    val asrModel: String = DEFAULT_ASR_MODEL,
    val translationEnabled: Boolean = true,
    val translationBackendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
    val translationBaseUrl: String = "",
    val translationApiKey: String = "",
    val translationModel: String = DEFAULT_TRANSLATION_MODEL,
    val sourceLanguage: String = "auto",
    val targetLanguage: String = "zh-CN",
    val lookaheadWindowMs: Long = 25_000L,
    val chunkDurationMs: Long = 15_000L,
    val contextWindowLines: Int = 2,
    val showBilingual: Boolean = true,
    val localModelId: OnDeviceAsrModelId = OnDeviceAsrModelId.SENSE_VOICE_INT8,
    val useSileroVad: Boolean = true,
) {
    val effectiveTranslationBaseUrl: String
        get() = translationBaseUrl.trim().ifBlank { asrBaseUrl.trim() }

    val effectiveTranslationApiKey: String
        get() = translationApiKey.trim().ifBlank { asrApiKey.trim() }

    fun sanitized(): AiSubtitleSettings = copy(
        asrBaseUrl = asrBaseUrl.trim(),
        asrApiKey = asrApiKey.trim(),
        asrModel = asrModel.trim(),
        translationBaseUrl = translationBaseUrl.trim(),
        translationApiKey = translationApiKey.trim(),
        translationModel = translationModel.trim(),
        sourceLanguage = sourceLanguage.trim().ifBlank { "auto" },
        targetLanguage = targetLanguage.trim(),
        lookaheadWindowMs = lookaheadWindowMs.coerceIn(MIN_LOOKAHEAD_WINDOW_MS, MAX_LOOKAHEAD_WINDOW_MS),
        chunkDurationMs = chunkDurationMs.coerceIn(MIN_CHUNK_DURATION_MS, MAX_CHUNK_DURATION_MS),
        contextWindowLines = contextWindowLines.coerceIn(0, MAX_CONTEXT_WINDOW_LINES),
    )

    fun toRuntimeConfig(): AiSubtitleConfig {
        val clean = sanitized()
        return AiSubtitleConfig(
            sourceLanguage = clean.sourceLanguage,
            targetLanguage = clean.targetLanguage.takeIf { clean.translationEnabled && it.isNotBlank() },
            lookaheadWindowMs = clean.lookaheadWindowMs,
            chunkDurationMs = clean.chunkDurationMs,
            contextWindowLines = clean.contextWindowLines,
        )
    }

    companion object {
        const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_ASR_MODEL = "whisper-1"
        const val DEFAULT_TRANSLATION_MODEL = "gpt-4o-mini"
        const val MIN_LOOKAHEAD_WINDOW_MS = 4_000L
        const val MAX_LOOKAHEAD_WINDOW_MS = 60_000L
        const val MIN_CHUNK_DURATION_MS = 2_000L
        const val MAX_CHUNK_DURATION_MS = 30_000L
        const val MAX_CONTEXT_WINDOW_LINES = 10
    }
}

/**
 * 可按需下载的端侧离线 ASR 模型标识（基于 sherpa-onnx INT8 ONNX）。
 */
@Serializable
enum class OnDeviceAsrModelId {
    SENSE_VOICE_INT8,
    PARAKEET_TDT_JA_INT8,
    PARAKEET_TDT_V3_INT8,
    FIRERED_ASR_CTC_ZH_EN_INT8,
    QWEN3_ASR_0_6B_INT8,
}

data class OnDeviceAsrModelSpec(
    val id: OnDeviceAsrModelId,
    val displayName: String,
    val languagesSummary: String,
    val approxSizeMb: Int,
    val archiveFileName: String,
    val downloadUrl: String,
    val mirrorUrl: String,
    val candidateUrls: List<String> = listOf(mirrorUrl, downloadUrl),
    val isAutoregressive: Boolean = false,
    val minRecommendedRamMb: Int = 4096,
    /** Hugging Face repo hosting the unpacked model files (preferred over the GitHub archive). */
    val hfRepo: String? = null,
    /** Repo-relative file paths that make up a usable model directory. */
    val hfFiles: List<String> = emptyList(),
) {
    /** HF-Mirror first (reachable from mainland China), official Hugging Face as fallback. */
    fun hfFileUrls(path: String): List<String> {
        val repo = hfRepo ?: return emptyList()
        return listOf(
            "https://hf-mirror.com/$repo/resolve/main/$path",
            "https://huggingface.co/$repo/resolve/main/$path",
        )
    }
}

/**
 * 可按需下载的端侧离线翻译模型标识。
 * 目前接入腾讯混元 Hy-MT3-1.8B 的 2bit GGUF（Q2_0C，约 573MB）。
 */
@Serializable
enum class OnDeviceTranslationModelId {
    HY_MT3_1_8B_2BIT,
}

data class OnDeviceTranslationModelSpec(
    val id: OnDeviceTranslationModelId,
    val displayName: String,
    val languagesSummary: String,
    val approxSizeMb: Int,
    val fileName: String,
    val downloadUrl: String,
    val mirrorUrl: String,
    val candidateUrls: List<String> = listOf(mirrorUrl, downloadUrl),
    val licenseName: String = "Apache-2.0",
    val minRecommendedRamMb: Int = 8192,
    val note: String = "",
)

object OnDeviceTranslationModelCatalog {
    private const val HF_BASE =
        "https://huggingface.co/AngelSlim/Hy-MT3-1.8B-2bit-GGUF/resolve/main"
    private const val HF_MIRROR_BASE =
        "https://hf-mirror.com/AngelSlim/Hy-MT3-1.8B-2bit-GGUF/resolve/main"

    const val HY_MT3_2BIT_FILE_NAME = "Hy-MT3-1.8B-2bit.gguf"

    val models: List<OnDeviceTranslationModelSpec> = listOf(
        OnDeviceTranslationModelSpec(
            id = OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
            displayName = "Hy-MT3 1.8B 2bit (GGUF Q2_0C)",
            languagesSummary = "102 语种 · 端侧离线翻译 · 约 573MB",
            approxSizeMb = 573,
            fileName = HY_MT3_2BIT_FILE_NAME,
            downloadUrl = "$HF_BASE/$HY_MT3_2BIT_FILE_NAME",
            mirrorUrl = "$HF_MIRROR_BASE/$HY_MT3_2BIT_FILE_NAME",
            licenseName = "Apache-2.0",
            minRecommendedRamMb = 8192,
            note = "2bit Q2_0C 量化，内置 llama.cpp 运行时；建议 8GB 及以上内存",
        ),
    )

    fun specFor(id: OnDeviceTranslationModelId): OnDeviceTranslationModelSpec =
        models.first { it.id == id }
}

sealed interface OnDeviceModelInstallState {
    data object NotInstalled : OnDeviceModelInstallState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long = 0L,
    ) : OnDeviceModelInstallState
    data class Extracting(val readBytes: Long = 0L, val totalBytes: Long = 0L) : OnDeviceModelInstallState
    data class Installed(val sizeBytes: Long) : OnDeviceModelInstallState
    data class Failed(val reason: String) : OnDeviceModelInstallState
}

object OnDeviceAsrModelCatalog {
    private const val RELEASE_BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"
    private val MIRROR_PREFIXES = listOf(
        "https://gh-proxy.org/",
        "https://hk.gh-proxy.org/",
        "https://ghproxy.net/",
    )

    const val LEGACY_SILERO_VAD_FILE_NAME = "silero_vad_v5.onnx"
    const val SILERO_VAD_FILE_NAME = "silero_vad_v6_3.onnx"
    const val SILERO_VAD_SHA256 = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"
    const val SILERO_VAD_URL =
        "https://raw.githubusercontent.com/snakers4/silero-vad/v6.3/src/silero_vad/data/silero_vad.onnx"
    val SILERO_VAD_CANDIDATE_URLS: List<String> =
        MIRROR_PREFIXES.map { "$it$SILERO_VAD_URL" } + listOf(SILERO_VAD_URL)

    val models: List<OnDeviceAsrModelSpec> = listOf(
        spec(
            id = OnDeviceAsrModelId.SENSE_VOICE_INT8,
            displayName = "SenseVoice Small (INT8)",
            languagesSummary = "中 / 英 / 日 / 韩 / 粤 · 极速 CTC + 自动标点",
            approxSizeMb = 158,
            archiveFileName = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2",
            minRecommendedRamMb = 4096,
            hfRepo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09",
            hfFiles = listOf("model.int8.onnx", "tokens.txt"),
        ),
        spec(
            id = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
            displayName = "Parakeet TDT-CTC 0.6B 日语 (INT8)",
            languagesSummary = "日语专精 · 高速 NeMo CTC",
            approxSizeMb = 467,
            archiveFileName = "sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8.tar.bz2",
            minRecommendedRamMb = 6144,
            hfRepo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8",
            hfFiles = listOf("model.int8.onnx", "tokens.txt"),
        ),
        spec(
            id = OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8,
            displayName = "Parakeet TDT 0.6B v3 (INT8)",
            languagesSummary = "英语 + 25 种欧洲语言 · NeMo TDT",
            approxSizeMb = 466,
            archiveFileName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            minRecommendedRamMb = 6144,
            hfRepo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            hfFiles = listOf(
                "encoder.int8.onnx",
                "decoder.int8.onnx",
                "joiner.int8.onnx",
                "tokens.txt",
            ),
        ),
        spec(
            id = OnDeviceAsrModelId.FIRERED_ASR_CTC_ZH_EN_INT8,
            displayName = "FireRedASR2 CTC 中英 (INT8)",
            languagesSummary = "中 / 英高精度 CTC",
            approxSizeMb = 496,
            archiveFileName = "sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25.tar.bz2",
            minRecommendedRamMb = 6144,
            hfRepo = "csukuangfj2/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25",
            hfFiles = listOf("model.int8.onnx", "tokens.txt"),
        ),
        spec(
            id = OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8,
            displayName = "Qwen3-ASR-0.6B (INT8)",
            languagesSummary = "52 语种/方言 · 自回归大模型",
            approxSizeMb = 838,
            archiveFileName = "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2",
            isAutoregressive = true,
            minRecommendedRamMb = 8192,
            hfRepo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            hfFiles = listOf(
                "conv_frontend.onnx",
                "encoder.int8.onnx",
                "decoder.int8.onnx",
                "tokenizer/merges.txt",
                "tokenizer/tokenizer_config.json",
                "tokenizer/vocab.json",
            ),
        ),
    )

    fun specFor(id: OnDeviceAsrModelId): OnDeviceAsrModelSpec =
        models.first { it.id == id }

    private fun spec(
        id: OnDeviceAsrModelId,
        displayName: String,
        languagesSummary: String,
        approxSizeMb: Int,
        archiveFileName: String,
        isAutoregressive: Boolean = false,
        minRecommendedRamMb: Int = 4096,
        hfRepo: String? = null,
        hfFiles: List<String> = emptyList(),
    ): OnDeviceAsrModelSpec {
        val direct = "$RELEASE_BASE/$archiveFileName"
        val candidates = MIRROR_PREFIXES.map { "$it$direct" } + direct
        return OnDeviceAsrModelSpec(
            id = id,
            displayName = displayName,
            languagesSummary = languagesSummary,
            approxSizeMb = approxSizeMb,
            archiveFileName = archiveFileName,
            downloadUrl = direct,
            mirrorUrl = candidates.first(),
            candidateUrls = candidates,
            isAutoregressive = isAutoregressive,
            minRecommendedRamMb = minRecommendedRamMb,
            hfRepo = hfRepo,
            hfFiles = hfFiles,
        )
    }
}

/**
 * 实时 AI 字幕会话对外暴露的状态机快照。
 */
sealed interface AiSubtitleSessionState {
    data object Idle : AiSubtitleSessionState

    data class Running(
        val activeCue: LiveSubtitleCue?,
        val bufferedUntilMs: Long,
        val processedCuesCount: Int,
        val backendKind: AiSubtitleBackendKind,
        val isNativeTrackMounted: Boolean = false,
        val recentCue: LiveSubtitleCue? = null,
    ) : AiSubtitleSessionState

    data class Error(
        val reason: String,
        val recoverable: Boolean = true,
    ) : AiSubtitleSessionState
}

/**
 * 将已定稿的 [LiveSubtitleCue] 序列导出为标准 UTF-8 SubRip (`.srt`) 文本，
 * 可直接写入 `ExternalSubtitleStore` 持久化并挂载到播放器。
 */
object SrtFormatter {

    fun format(
        cues: List<LiveSubtitleCue>,
        bilingual: Boolean = true,
    ): String {
        val committed = cues
            .asSequence()
            .filter { !it.isProvisional && it.endMs > it.startMs }
            .filter { cue ->
                cue.originalText.isNotBlank() || !cue.translatedText.isNullOrBlank()
            }
            .sortedWith(compareBy<LiveSubtitleCue> { it.startMs }.thenBy { it.endMs })
            .toList()
        if (committed.isEmpty()) return ""

        return buildString {
            committed.forEachIndexed { index, cue ->
                append(index + 1)
                append('\n')
                append(formatTimestamp(cue.startMs))
                append(" --> ")
                append(formatTimestamp(cue.endMs))
                append('\n')
                val original = cue.originalText.trim()
                val translated = cue.translatedText?.trim().orEmpty()
                when {
                    bilingual && translated.isNotEmpty() && original.isNotEmpty() -> {
                        append(translated)
                        append('\n')
                        append(original)
                    }
                    translated.isNotEmpty() -> append(translated)
                    else -> append(original)
                }
                append("\n\n")
            }
        }
    }

    fun parse(
        srt: String,
        bilingual: Boolean = true,
    ): List<LiveSubtitleCue> {
        if (srt.isBlank()) return emptyList()
        val normalized = srt.replace("\r\n", "\n").replace('\r', '\n').trim()
        val blocks = normalized.split(Regex("""\n\s*\n+"""))
        val cues = mutableListOf<LiveSubtitleCue>()
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.size < 2) continue
            val timeLineIdx = lines.indexOfFirst { TIMESTAMP_RANGE_REGEX.matches(it.trim()) }
            if (timeLineIdx < 0) continue
            val match = TIMESTAMP_RANGE_REGEX.matchEntire(lines[timeLineIdx].trim()) ?: continue
            val startMs = parseTimestamp(match.groupValues[1]) ?: continue
            val endMs = parseTimestamp(match.groupValues[2]) ?: continue
            if (endMs <= startMs) continue

            val textLines = lines.drop(timeLineIdx + 1).map { it.trim() }.filter { it.isNotEmpty() }
            if (textLines.isEmpty()) continue

            val (originalText, translatedText) = if (bilingual && textLines.size >= 2) {
                textLines.drop(1).joinToString(" ") to textLines.first()
            } else {
                textLines.joinToString(" ") to null
            }
            cues += LiveSubtitleCue(
                startMs = startMs,
                endMs = endMs,
                originalText = originalText,
                translatedText = translatedText,
                isProvisional = false,
            )
        }
        return cues
    }

    private fun parseTimestamp(raw: String): Long? {
        val m = TIMESTAMP_REGEX.matchEntire(raw.trim()) ?: return null
        val h = m.groupValues[1].toLongOrNull() ?: return null
        val min = m.groupValues[2].toLongOrNull() ?: return null
        val s = m.groupValues[3].toLongOrNull() ?: return null
        val ms = m.groupValues[4].padEnd(3, '0').take(3).toLongOrNull() ?: return null
        return h * 3_600_000L + min * 60_000L + s * 1_000L + ms
    }

    private val TIMESTAMP_REGEX = Regex("""(\d{1,3}):(\d{2}):(\d{2})[,.](\d{1,3})""")
    private val TIMESTAMP_RANGE_REGEX =
        Regex("""(\d{1,3}:\d{2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,3}:\d{2}:\d{2}[,.]\d{1,3}).*""")

    private fun formatTimestamp(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        val millis = clamped % 1_000L
        return buildString(12) {
            append(hours.toString().padStart(2, '0'))
            append(':')
            append(minutes.toString().padStart(2, '0'))
            append(':')
            append(seconds.toString().padStart(2, '0'))
            append(',')
            append(millis.toString().padStart(3, '0'))
        }
    }
}
