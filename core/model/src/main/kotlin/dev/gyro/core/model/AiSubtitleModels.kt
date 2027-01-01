package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * Runtime backend kind of a speech recognition / translation engine.
 * Upper orchestration depends only on the contract interface; this enum separates capability display from setting hints.
 */
@Serializable
enum class AiSubtitleBackendKind {
    CLOUD_OPENAI_COMPATIBLE,
    ON_DEVICE_LOCAL,
}

/** Raw mono PCM16 audio slice fed into the VAD / ASR pipeline (with an exact media time range). */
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

/** One timeline cue of AI live subtitles; supports source text, translation and an unfinalized streaming state. */
data class LiveSubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String? = null,
    val isProvisional: Boolean = false,
)

/** Configuration for lookahead decoding and the live subtitle pipeline. */
data class AiSubtitleConfig(
    val sourceLanguage: String = "auto",
    val targetLanguage: String? = null,
    val lookaheadWindowMs: Long = 25_000L,
    val chunkDurationMs: Long = 15_000L,
    val contextWindowLines: Int = 2,
)

private val LANGUAGE_ROOT_ALIASES = mapOf(
    "auto" to "auto",
    "zh" to "zh", "zho" to "zh", "chi" to "zh", "chs" to "zh", "cht" to "zh", "cmn" to "zh", "yue" to "zh",
    "en" to "en", "eng" to "en",
    "ja" to "ja", "jpn" to "ja",
    "ko" to "ko", "kor" to "ko",
    "es" to "es", "spa" to "es",
    "fr" to "fr", "fra" to "fr", "fre" to "fr",
    "de" to "de", "deu" to "de", "ger" to "de",
    "ru" to "ru", "rus" to "ru",
)

private val LANGUAGE_ROOT_KEYWORDS = listOf(
    "简" to "zh", "繁" to "zh", "中" to "zh",
    "英" to "en",
    "日" to "ja",
    "韩" to "ko",
)

private fun canonicalLanguageRoot(code: String): String {
    val normalized = code.trim().lowercase().replace('_', '-')
    val prefix = normalized.substringBefore('-')
    LANGUAGE_ROOT_ALIASES[normalized]?.let { return it }
    LANGUAGE_ROOT_ALIASES[prefix]?.let { return it }
    LANGUAGE_ROOT_KEYWORDS.firstOrNull { (kw, _) -> normalized.contains(kw) }?.let { return it.second }
    return prefix
}

fun isSameLanguageFamily(trackLang: String?, targetLang: String): Boolean {
    val track = trackLang?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val target = targetLang.trim().takeIf { it.isNotEmpty() } ?: return false
    val trackRoot = canonicalLanguageRoot(track)
    val targetRoot = canonicalLanguageRoot(target)
    if (trackRoot == "auto" || trackRoot == "und" || targetRoot == "auto") return false
    return trackRoot == targetRoot
}

fun formatTargetLanguageLabel(code: String): String {
    val clean = code.trim()
    return when (clean.lowercase().replace('_', '-')) {
        "zh-cn", "zh-hans", "zh", "chs" -> "简体中文"
        "zh-tw", "zh-hk", "zh-hant", "cht" -> "繁體中文"
        "en", "en-us", "en-gb", "eng" -> "English"
        "ja", "ja-jp", "jpn" -> "日本語"
        "ko", "ko-kr", "kor" -> "한국어"
        "es", "es-es", "spa" -> "Español"
        "fr", "fr-fr", "fra", "fre" -> "Français"
        "de", "de-de", "deu", "ger" -> "Deutsch"
        "ru", "ru-ru", "rus" -> "Русский"
        else -> clean.ifEmpty { "简体中文" }
    }
}

/** Default translucent black backing for AI subtitles: improves readability on bright backgrounds and signals this is a draggable independent subtitle layer. */
const val AI_SUBTITLE_DEFAULT_BACKDROP_HEX = "#8C000000"

/**
 * Display, position and style configuration of the AI subtitle overlay.
 * Position follows avoidance rules by default; once free dragging is enabled and a manual position exists, avoidance is ignored.
 */
@Serializable
data class AiSubtitleOverlaySettings(
    val visible: Boolean = true,
    val avoidNativeSubtitle: Boolean = true,
    val freeDrag: Boolean = false,
    /** Vertical top-edge fraction after manual dragging (0..1); null means automatic layout. */
    val anchorFraction: Float? = null,
    val followSubtitleStyle: Boolean = true,
    val scale: Double = 1.0,
    val textColor: String = SUBTITLE_COLOR_WHITE,
    val backColor: String = AI_SUBTITLE_DEFAULT_BACKDROP_HEX,
    val borderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
)

/** AI live subtitle configuration persisted in DataStore. */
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
    val overlay: AiSubtitleOverlaySettings = AiSubtitleOverlaySettings(),
    val localModelId: OnDeviceAsrModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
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
        overlay = overlay.copy(
            anchorFraction = overlay.anchorFraction?.coerceIn(0f, 1f),
            scale = overlay.scale.coerceIn(0.5, 3.0),
            textColor = overlay.textColor.trim().ifBlank { SUBTITLE_COLOR_WHITE },
            backColor = overlay.backColor.trim().ifBlank { AI_SUBTITLE_DEFAULT_BACKDROP_HEX },
            borderSize = overlay.borderSize.coerceIn(0.0, 6.0),
        ),
    )

    /**
     * Target language that should actually be sent to the translation engine.
     * Returns null when translation is disabled/blank or when the on-device ASR model's language
     * already matches the target language (no translation needed).
     */
    fun effectiveTranslationTarget(): String? {
        if (!translationEnabled) return null
        val target = targetLanguage.trim()
        if (target.isEmpty()) return null
        val targetRoot = canonicalLanguageRoot(target)
        val skipSameLanguage = if (backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
            targetRoot in OnDeviceAsrModelCatalog.specFor(localModelId).sourceLanguageCodes
        } else {
            val sourceRoot = canonicalLanguageRoot(sourceLanguage)
            sourceRoot.isNotEmpty() && sourceRoot != "auto" && sourceRoot == targetRoot
        }
        return if (skipSameLanguage) null else target
    }

    fun toRuntimeConfig(): AiSubtitleConfig {
        val clean = sanitized()
        return AiSubtitleConfig(
            sourceLanguage = clean.sourceLanguage,
            targetLanguage = clean.effectiveTranslationTarget(),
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

/** On-demand downloadable on-device offline ASR model ids (sherpa-onnx INT8 ONNX). */
@Serializable
enum class OnDeviceAsrModelId {
    PARAKEET_TDT_JA_INT8,
    PARAKEET_TDT_V3_INT8,
    FIRERED_ASR_CTC_ZH_EN_INT8,
    QWEN3_ASR_0_6B_INT8,
}

/** Pinned Hugging Face file metadata so mirror downloads can be verified against official bytes. */
data class OnDeviceAsrModelFile(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class OnDeviceAsrModelSpec(
    val id: OnDeviceAsrModelId,
    val displayName: String,
    val languagesSummary: String,
    val approxSizeMb: Int,
    val archiveFileName: String,
    val downloadUrl: String,
    val mirrorUrl: String,
    val archiveSha256: String,
    val candidateUrls: List<String> = listOf(mirrorUrl, downloadUrl),
    val isAutoregressive: Boolean = false,
    val minRecommendedRamMb: Int = 4096,
    /** Canonical language roots (e.g. "ja", "zh", "en") that this model transcribes. */
    val sourceLanguageCodes: Set<String> = emptySet(),
    /** Hugging Face repo hosting the unpacked model files (preferred over the GitHub archive). */
    val hfRepo: String? = null,
    /** Immutable Hugging Face commit used for all [hfFiles] URLs. */
    val hfCommit: String? = null,
    /** Unpacked model files with exact size and SHA-256 pinned from official Hugging Face metadata. */
    val hfFiles: List<OnDeviceAsrModelFile> = emptyList(),
) {
    /** HF-Mirror first (reachable from mainland China), official Hugging Face as fallback. */
    fun hfFileUrls(path: String): List<String> {
        val repo = hfRepo ?: return emptyList()
        val commit = hfCommit ?: return emptyList()
        return listOf(
            "https://hf-mirror.com/$repo/resolve/$commit/$path",
            "https://huggingface.co/$repo/resolve/$commit/$path",
        )
    }
}

/**
 * On-demand downloadable on-device offline translation model ids.
 * Currently integrates Tencent Hunyuan Hy-MT3-1.8B 2bit GGUF (Q2_0C, about 573MB).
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
    val sha256: String,
    val candidateUrls: List<String> = listOf(mirrorUrl, downloadUrl),
    val licenseName: String = "Apache-2.0",
    val minRecommendedRamMb: Int = 8192,
    val note: String = "",
)

object OnDeviceTranslationModelCatalog {
    private const val HF_COMMIT = "b00d5c27b158c101a77a6757063df303c844895c"
    private const val HF_BASE =
        "https://huggingface.co/AngelSlim/Hy-MT3-1.8B-2bit-GGUF/resolve/$HF_COMMIT"
    private const val HF_MIRROR_BASE =
        "https://hf-mirror.com/AngelSlim/Hy-MT3-1.8B-2bit-GGUF/resolve/$HF_COMMIT"

    const val HY_MT3_2BIT_FILE_NAME = "Hy-MT3-1.8B-2bit.gguf"
    const val HY_MT3_2BIT_SHA256 =
        "e31af55485fc56411d18b6616388579bc3dc6f7b88be3c0f68d1ca6fbdf24c88"

    val models: List<OnDeviceTranslationModelSpec> = listOf(
        OnDeviceTranslationModelSpec(
            id = OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
            displayName = "Hy-MT3 1.8B 2bit (GGUF Q2_0C)",
            languagesSummary = "102 语种 · 端侧离线翻译 · 约 573MB",
            approxSizeMb = 573,
            fileName = HY_MT3_2BIT_FILE_NAME,
            downloadUrl = "$HF_BASE/$HY_MT3_2BIT_FILE_NAME",
            mirrorUrl = "$HF_MIRROR_BASE/$HY_MT3_2BIT_FILE_NAME",
            sha256 = HY_MT3_2BIT_SHA256,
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
            id = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
            displayName = "Parakeet TDT-CTC 0.6B 日语 (INT8)",
            languagesSummary = "日语专精 · 高速 NeMo CTC",
            approxSizeMb = 467,
            archiveFileName = "sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8.tar.bz2",
            archiveSha256 = "13ee279abd77f397022a67d0f80ce6a28ce22c60e95c94dbf60b5d13ca948a1c",
            minRecommendedRamMb = 6144,
            sourceLanguageCodes = setOf("ja"),
            hfRepo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8",
            hfCommit = "bef18eb066808c90bd0f5df5be685767b0732de8",
            hfFiles = listOf(
                OnDeviceAsrModelFile(
                    path = "model.int8.onnx",
                    sizeBytes = 655542604L,
                    sha256 = "3addd00ef5bd1742078389e540b77394e4a508bdf2f4c9ad1b4a76d93e76598e",
                ),
                OnDeviceAsrModelFile(
                    path = "tokens.txt",
                    sizeBytes = 28557L,
                    sha256 = "732f64c53909f2620c713f4106b487d92e6f54a6915b3cd3d1dbd32f9f4f392a",
                ),
            ),
        ),
        spec(
            id = OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8,
            displayName = "Parakeet TDT 0.6B v3 (INT8)",
            languagesSummary = "英语 + 25 种欧洲语言 · NeMo TDT",
            approxSizeMb = 466,
            archiveFileName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            archiveSha256 = "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d",
            minRecommendedRamMb = 6144,
            sourceLanguageCodes = setOf("en"),
            hfRepo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            hfCommit = "1b9656b62082e659d631466eedad15e7fa75b2e0",
            hfFiles = listOf(
                OnDeviceAsrModelFile(
                    path = "encoder.int8.onnx",
                    sizeBytes = 653312901L,
                    sha256 = "75746d7d8c3c386eb12e4a853f97bc821c577f2635aba078777ed3466c5dfd2f",
                ),
                OnDeviceAsrModelFile(
                    path = "decoder.int8.onnx",
                    sizeBytes = 11845274L,
                    sha256 = "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
                ),
                OnDeviceAsrModelFile(
                    path = "joiner.int8.onnx",
                    sizeBytes = 6355277L,
                    sha256 = "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
                ),
                OnDeviceAsrModelFile(
                    path = "tokens.txt",
                    sizeBytes = 93939L,
                    sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
                ),
            ),
        ),
        spec(
            id = OnDeviceAsrModelId.FIRERED_ASR_CTC_ZH_EN_INT8,
            displayName = "FireRedASR2 CTC 中英 (INT8)",
            languagesSummary = "中 / 英高精度 CTC",
            approxSizeMb = 496,
            archiveFileName = "sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25.tar.bz2",
            archiveSha256 = "1da8b737ecc5e29f36759a4460c754863e7c919a4ba325aea187331fbfc83274",
            minRecommendedRamMb = 6144,
            sourceLanguageCodes = setOf("zh", "en"),
            hfRepo = "csukuangfj2/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25",
            hfCommit = "423be1acfdc5d8aaa5a485fb6263fe4ea8570b06",
            hfFiles = listOf(
                OnDeviceAsrModelFile(
                    path = "model.int8.onnx",
                    sizeBytes = 775861420L,
                    sha256 = "ca3dbabd82170110cc0b343c2890866d449984bc9cd92b9a18371ff80a81bb99",
                ),
                OnDeviceAsrModelFile(
                    path = "tokens.txt",
                    sizeBytes = 79172L,
                    sha256 = "1bc613de2112d257e61a349c3e72d1b1a9cf19c33d3ca954197ad2171e5ea07b",
                ),
            ),
        ),
        spec(
            id = OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8,
            displayName = "Qwen3-ASR-0.6B (INT8)",
            languagesSummary = "52 语种/方言 · 自回归大模型",
            approxSizeMb = 838,
            archiveFileName = "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2",
            archiveSha256 = "393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96",
            isAutoregressive = true,
            minRecommendedRamMb = 8192,
            hfRepo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            hfCommit = "68818b2313fe77bd06f6a7c5068ff3ef59d02b8a",
            hfFiles = listOf(
                OnDeviceAsrModelFile(
                    path = "conv_frontend.onnx",
                    sizeBytes = 44148281L,
                    sha256 = "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e",
                ),
                OnDeviceAsrModelFile(
                    path = "encoder.int8.onnx",
                    sizeBytes = 182491662L,
                    sha256 = "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9",
                ),
                OnDeviceAsrModelFile(
                    path = "decoder.int8.onnx",
                    sizeBytes = 755914231L,
                    sha256 = "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771",
                ),
                OnDeviceAsrModelFile(
                    path = "tokenizer/merges.txt",
                    sizeBytes = 1671853L,
                    sha256 = "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5",
                ),
                OnDeviceAsrModelFile(
                    path = "tokenizer/tokenizer_config.json",
                    sizeBytes = 12487L,
                    sha256 = "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c",
                ),
                OnDeviceAsrModelFile(
                    path = "tokenizer/vocab.json",
                    sizeBytes = 2776833L,
                    sha256 = "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910",
                ),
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
        archiveSha256: String,
        isAutoregressive: Boolean = false,
        minRecommendedRamMb: Int = 4096,
        sourceLanguageCodes: Set<String> = emptySet(),
        hfRepo: String? = null,
        hfCommit: String? = null,
        hfFiles: List<OnDeviceAsrModelFile> = emptyList(),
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
            archiveSha256 = archiveSha256,
            candidateUrls = candidates,
            isAutoregressive = isAutoregressive,
            minRecommendedRamMb = minRecommendedRamMb,
            sourceLanguageCodes = sourceLanguageCodes,
            hfRepo = hfRepo,
            hfCommit = hfCommit,
            hfFiles = hfFiles,
        )
    }
}

/** State machine snapshot exposed by a live AI subtitle session. */
sealed interface AiSubtitleSessionState {
    data object Idle : AiSubtitleSessionState

    data class Running(
        val activeCue: LiveSubtitleCue?,
        val bufferedUntilMs: Long,
        val processedCuesCount: Int,
        val backendKind: AiSubtitleBackendKind,
        val recentCue: LiveSubtitleCue? = null,
    ) : AiSubtitleSessionState

    data class Error(
        val reason: String,
        val recoverable: Boolean = true,
    ) : AiSubtitleSessionState
}

/**
 * Exports finalized [LiveSubtitleCue] items as standard UTF-8 SubRip (`.srt`) text,
 * directly writable to `ExternalSubtitleStore` for persistence and attaching to the player.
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
