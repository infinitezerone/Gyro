package dev.gyro.core.model

/**
 * 语音识别 / 翻译引擎所属的运行后端类型。
 * 上层编排仅依赖契约接口，通过此枚举区分能力展示与设置提示。
 */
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
    val lookaheadWindowMs: Long = 12_000L,
    val chunkDurationMs: Long = 8_000L,
    val contextWindowLines: Int = 3,
)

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
