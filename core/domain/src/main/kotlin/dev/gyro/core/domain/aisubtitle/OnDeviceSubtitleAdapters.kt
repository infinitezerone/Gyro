package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.OnDeviceTranscriptionResult
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.CancellationException

/**
 * 优先使用 Silero VAD 进行人声切分；若未启用、未下载模型或原生调用异常，则平滑回退到能量阈值 VAD。
 */
class SileroWithFallbackVad(
    private val runtime: OnDeviceSpeechRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val fallbackVad: SpeechActivityDetector = EnergyThresholdVad(),
    private val settingsProvider: () -> AiSubtitleSettings,
    private val onLog: (String) -> Unit = {},
) : SpeechActivityDetector {

    @Volatile
    private var lastReportedMode: String? = null

    @Volatile
    private var lastReportedAtNanos = 0L

    override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> {
        val settings = settingsProvider()
        if (!settings.useSileroVad) {
            reportFallback("disabled")
            return fallbackVad.detectSpeechSpans(segment)
        }
        val activeRuntime = runtime
        if (activeRuntime == null) {
            reportFallback("runtime_unavailable")
            return fallbackVad.detectSpeechSpans(segment)
        }
        val vadFile = modelManager?.resolveSileroVadFile()
        if (vadFile == null) {
            reportFallback("model_missing")
            return fallbackVad.detectSpeechSpans(segment)
        }
        return try {
            val vadConfig = SubtitlePipelineProfileResolver.vadConfigFor(
                SubtitlePipelineProfileResolver.asrFamilyFor(settings.backendKind, settings.localModelId),
            )
            val spans = activeRuntime.detectSpeech(vadFile.absolutePath, segment, vadConfig)
            reportSelected()
            spans
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            // Silero VAD 模型损坏或推理异常时降级到能量阈值 VAD，保证字幕不中断
            reportFallback("inference_failed", t.diagnosticName())
            fallbackVad.detectSpeechSpans(segment)
        }
    }

    private fun reportFallback(reason: String, errorClass: String? = null) {
        val key = "energy:$reason:${errorClass.orEmpty()}"
        report(
            key = key,
            line = buildString {
                append("subtitle_metric stage=event event=vad_fallback from=silero to=energy")
                append(" reason=").append(reason)
                append(" path=legacy")
                if (!errorClass.isNullOrBlank()) append(" error=").append(errorClass)
            },
        )
    }

    private fun reportSelected() {
        report(
            key = "silero",
            line = "subtitle_metric stage=event event=vad_selected vad=silero path=legacy",
        )
    }

    private fun report(key: String, line: String) {
        val now = System.nanoTime()
        if (key == lastReportedMode && now - lastReportedAtNanos < REPORT_DEDUP_NANOS) return
        lastReportedMode = key
        lastReportedAtNanos = now
        onLog(line)
    }

    private companion object {
        const val REPORT_DEDUP_NANOS = 10_000_000_000L
    }
}

/**
 * 打开端侧连续状态机 TEN/Silero VAD 会话；若未启用或未下载模型则返回 null 交由调用方回退。
 */
class SileroStreamingVadFactory(
    private val runtime: OnDeviceSpeechRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val settingsProvider: () -> AiSubtitleSettings,
    private val onLog: (String) -> Unit = {},
) : StreamingVadFactory {

    override val id: String = "silero"

    override suspend fun openSession(): StreamingVadSession? {
        val settings = settingsProvider()
        if (!settings.useSileroVad) {
            reportUnavailable("disabled")
            return null
        }
        val activeRuntime = runtime
        if (activeRuntime == null) {
            reportUnavailable("runtime_unavailable")
            return null
        }
        val vadFile = modelManager?.resolveSileroVadFile()
        if (vadFile == null) {
            reportUnavailable("model_missing")
            return null
        }
        return try {
            val vadConfig = SubtitlePipelineProfileResolver.vadConfigFor(
                SubtitlePipelineProfileResolver.asrFamilyFor(settings.backendKind, settings.localModelId),
            )
            activeRuntime.openVadSession(vadFile.absolutePath, vadConfig = vadConfig).also { session ->
                if (session == null) reportUnavailable("open_failed")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            reportUnavailable("open_failed", t.diagnosticName())
            null
        }
    }

    private fun reportUnavailable(reason: String, errorClass: String? = null) {
        onLog(
            buildString {
                append("subtitle_metric stage=event event=vad_unavailable vad=silero reason=").append(reason)
                if (!errorClass.isNullOrBlank()) append(" error=").append(errorClass)
            },
        )
    }
}

/**
 * 基于 sherpa-onnx 端侧离线模型的语音识别引擎适配器。
 */
class OnDeviceSherpaTranscriptionEngine(
    private val runtime: OnDeviceSpeechRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val settingsProvider: () -> AiSubtitleSettings,
) : SpeechTranscriptionEngine {

    override val id: String = "sherpa-onnx-on-device"
    override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL

    override fun isAvailable(): Boolean {
        if (runtime == null || modelManager == null) return false
        val modelId = settingsProvider().localModelId
        return modelManager.resolveInstalledModelDir(modelId) != null
    }

    override suspend fun transcribe(
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue> {
        val activeRuntime = runtime
            ?: throw IllegalStateException("On-device speech runtime is unavailable")
        val manager = modelManager
            ?: throw IllegalStateException("On-device model manager is unavailable")
        val modelId = settingsProvider().localModelId
        val modelDir = manager.resolveInstalledModelDir(modelId)
            ?: throw IllegalStateException("Offline ASR model $modelId is not installed")

        val result = activeRuntime.transcribeDetailed(
            modelId = modelId,
            modelDir = modelDir.absolutePath,
            segment = segment,
            languageHint = sourceLanguage,
        )
        val useTokenSplit = SubtitlePipelineProfileResolver.asrFamilyFor(
            AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            modelId,
        ) == AsrModelFamily.ON_DEVICE_CTC_TDT
        if (useTokenSplit) {
            return splitCuesByTokenTimestamps(segment, result)
        }
        val text = result.text.trim()
        if (text.isBlank()) return emptyList()
        return listOf(
            LiveSubtitleCue(
                startMs = segment.startMs,
                endMs = segment.endMs,
                originalText = text,
            ),
        )
    }
}

private val controlTagRegex = Regex("""^<\|[^|]+\|>$""")
private val multiSpaceRegex = Regex("""\s+""")
private val punctuationOnlyTokenRegex = Regex("""^[\p{P}\p{S}\s]+$""")
private val leadingSentencePunctRegex = Regex("""^[。、.,]+""")
private val jaContinuationPrefixes = listOf(
    "を", "が", "に", "で", "は", "と", "の", "も", "へ", "や", "て", "けど", "だけど", "から", "ので",
)

private data class TimedToken(val token: String, val timeSec: Float)

internal fun splitCuesByTokenTimestamps(
    segment: AudioPcmSegment,
    result: OnDeviceTranscriptionResult,
    pauseThresholdSec: Float = 0.75f,
): List<LiveSubtitleCue> {
    val fallbackText = result.text.trim()
    val valid = collectValidTimedTokens(result)
        ?: return fallbackCues(segment, fallbackText)
    if (valid.isEmpty()) return fallbackCues(segment, fallbackText)

    val groups = groupTimedTokensByPause(valid, pauseThresholdSec)
    val cues = groups.indices.mapNotNull { idx -> buildLiveCueFromGroup(segment, groups, idx) }
    return if (cues.isEmpty()) fallbackCues(segment, fallbackText) else cues
}

private fun fallbackCues(segment: AudioPcmSegment, fallbackText: String): List<LiveSubtitleCue> =
    if (fallbackText.isBlank()) emptyList() else listOf(LiveSubtitleCue(segment.startMs, segment.endMs, fallbackText))

private fun collectValidTimedTokens(result: OnDeviceTranscriptionResult): List<TimedToken>? {
    val tokens = result.tokens
    val timestamps = result.timestampsSec
    if (tokens.size != timestamps.size || tokens.size < 2 || timestamps.none { it > 0f }) return null
    return buildList {
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.isBlank() || controlTagRegex.matches(tok.trim())) continue
            add(TimedToken(tok, timestamps[i].coerceAtLeast(0f)))
        }
    }
}

private fun groupTimedTokensByPause(
    valid: List<TimedToken>,
    pauseThresholdSec: Float,
): List<List<TimedToken>> {
    val groups = mutableListOf<MutableList<TimedToken>>()
    var current = mutableListOf(valid.first())
    for (i in 1 until valid.size) {
        val prev = valid[i - 1]
        val curr = valid[i]
        if (shouldStartNewCueGroup(current, prev, curr, pauseThresholdSec)) {
            groups += current
            current = mutableListOf(curr)
        } else {
            current += curr
        }
    }
    groups += current
    return groups
}

private fun shouldStartNewCueGroup(
    current: List<TimedToken>,
    prev: TimedToken,
    curr: TimedToken,
    pauseThresholdSec: Float,
): Boolean {
    val currClean = curr.token.replace('\u2581', ' ').trim()
    if (punctuationOnlyTokenRegex.matches(currClean)) return false
    val gap = curr.timeSec - prev.timeSec
    if (gap < pauseThresholdSec) return false
    val startsWithParticle = jaContinuationPrefixes.any { currClean.startsWith(it) }
    if (startsWithParticle) return false
    val currentContentLen = current.joinToString("") { it.token }
        .replace('\u2581', ' ')
        .count { !it.isWhitespace() && !punctuationOnlyTokenRegex.matches(it.toString()) }
    return currentContentLen >= 4 || gap >= 1.1f
}

private fun buildLiveCueFromGroup(
    segment: AudioPcmSegment,
    groups: List<List<TimedToken>>,
    idx: Int,
): LiveSubtitleCue? {
    val group = groups[idx]
    val joined = group.joinToString(separator = "") { it.token }
        .replace('\u2581', ' ')
        .replace(multiSpaceRegex, " ")
        .trim()
        .replace(leadingSentencePunctRegex, "")
        .trim()
    if (joined.isBlank() || punctuationOnlyTokenRegex.matches(joined)) return null

    val groupStartMs = (segment.startMs + (group.first().timeSec * 1000f).toLong())
        .coerceIn(segment.startMs, segment.endMs)
    val rawEndSec = if (idx + 1 < groups.size) {
        groups[idx + 1].first().timeSec
    } else {
        group.last().timeSec + 0.35f
    }
    val groupEndMs = (segment.startMs + (rawEndSec * 1000f).toLong())
        .coerceIn((groupStartMs + 1L).coerceAtMost(segment.endMs), segment.endMs)
    return if (groupEndMs > groupStartMs) {
        LiveSubtitleCue(startMs = groupStartMs, endMs = groupEndMs, originalText = joined)
    } else {
        null
    }
}
