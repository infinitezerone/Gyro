package dev.gyro.engine

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.OnDeviceTranscriptionResult
import dev.gyro.engine.api.StreamingVadSession
import dev.gyro.engine.api.VadSessionConfig
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 基于 sherpa-onnx 的端侧离线 Silero VAD 与多模型 ASR 运行时。
 *
 * 懒加载并按路径/模型 ID 缓存原生实例；切换模型或释放时安全销毁旧实例。
 */
class SherpaOnnxSpeechRuntime @JvmOverloads constructor(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OnDeviceSpeechRuntime {

    private val vadMutex = Mutex()
    private val asrMutex = Mutex()

    private var loadedVadPath: String? = null
    private var loadedVadSampleRate: Int? = null
    private var loadedVadConfig: VadSessionConfig? = null
    private var vad: Vad? = null

    private var loadedAsrKey: Pair<OnDeviceAsrModelId, String>? = null
    private var loadedLanguageHint: String? = null
    private var recognizer: OfflineRecognizer? = null

    override suspend fun detectSpeech(
        vadModelPath: String,
        segment: AudioPcmSegment,
    ): List<AudioPcmSegment> = detectSpeech(vadModelPath, segment, VadSessionConfig())

    override suspend fun detectSpeech(
        vadModelPath: String,
        segment: AudioPcmSegment,
        vadConfig: VadSessionConfig,
    ): List<AudioPcmSegment> = withContext(ioDispatcher) {
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs || segment.sampleRateHz <= 0) {
            return@withContext emptyList()
        }
        vadMutex.withLock {
            runWithBackgroundPriority {
                val activeVad = ensureVadLocked(vadModelPath, segment.sampleRateHz, vadConfig)
                activeVad.reset()
                val floatSamples = pcm16LeToFloatArray(segment.pcm16)
                val result = mutableListOf<AudioPcmSegment>()
                val windowSize = SILERO_VAD_WINDOW_SIZE

                var offset = 0
                val window = FloatArray(windowSize)
                while (offset < floatSamples.size) {
                    val count = minOf(windowSize, floatSamples.size - offset)
                    if (count < windowSize) java.util.Arrays.fill(window, 0f)
                    System.arraycopy(floatSamples, offset, window, 0, count)
                    activeVad.acceptWaveform(window)
                    drainVadSegments(activeVad, segment, floatSamples, vadConfig.minEmittedSpeechMs, result)
                    offset += windowSize
                }
                activeVad.flush()
                drainVadSegments(activeVad, segment, floatSamples, vadConfig.minEmittedSpeechMs, result)
                activeVad.reset()
                result
            }
        }
    }

    override suspend fun transcribe(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): String = transcribeDetailed(modelId, modelDir, segment, languageHint).text

    override suspend fun transcribeDetailed(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): OnDeviceTranscriptionResult = withContext(ioDispatcher) {
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs || segment.sampleRateHz <= 0) {
            return@withContext OnDeviceTranscriptionResult("")
        }
        val normalizedLang = normalizeLanguageHint(languageHint)
        asrMutex.withLock {
            runWithBackgroundPriority {
                val activeRecognizer = ensureRecognizerLocked(modelId, modelDir, normalizedLang)
                val stream = activeRecognizer.createStream()
                try {
                    stream.acceptWaveform(pcm16LeToFloatArray(segment.pcm16), segment.sampleRateHz)
                    activeRecognizer.decode(stream)
                    val result = activeRecognizer.getResult(stream)
                    OnDeviceTranscriptionResult(
                        text = sanitizeSherpaText(result.text),
                        tokens = result.tokens.toList(),
                        timestampsSec = result.timestamps.toList(),
                    )
                } finally {
                    stream.release()
                }
            }
        }
    }

    override suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int,
    ): StreamingVadSession = openVadSession(vadModelPath, sampleRateHz, VadSessionConfig())

    override suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int,
        vadConfig: VadSessionConfig,
    ): StreamingVadSession = withContext(ioDispatcher) {
        vadMutex.withLock {
            val activeVad = ensureVadLocked(vadModelPath, sampleRateHz, vadConfig)
            activeVad.reset()
        }
        SherpaStreamingVadSession(
            vadModelPath = vadModelPath,
            sampleRateHz = sampleRateHz,
            windowSize = SILERO_VAD_WINDOW_SIZE,
            vadConfig = vadConfig,
        )
    }

    private inner class SherpaStreamingVadSession(
        private val vadModelPath: String,
        private val sampleRateHz: Int,
        private val windowSize: Int,
        private val vadConfig: VadSessionConfig,
    ) : StreamingVadSession {
        private var sessionOriginMs: Long? = null
        private var expectedNextMs: Long? = null
        private val window = FloatArray(windowSize)
        private var windowFill = 0
        private val history = FloatSampleRing(sampleRateHz * STREAM_HISTORY_SECONDS)
        @Volatile
        private var closed = false

        override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> = withContext(ioDispatcher) {
            if (closed || segment.pcm16.isEmpty() || segment.endMs <= segment.startMs || segment.sampleRateHz <= 0) {
                return@withContext emptyList()
            }
            val incoming = pcm16LeToFloatArray(segment.pcm16)
            vadMutex.withLock {
                if (closed) return@withLock emptyList()
                val activeVad = ensureVadLocked(vadModelPath, sampleRateHz, vadConfig)
                val out = mutableListOf<AudioPcmSegment>()

                val prevExpected = expectedNextMs
                if (prevExpected != null && abs(segment.startMs - prevExpected) > STREAM_DISCONTINUITY_MS) {
                    drainRemainderAndFlushLocked(activeVad, out)
                }
                if (sessionOriginMs == null) {
                    sessionOriginMs = segment.startMs
                }
                history.append(incoming)
                var offset = 0
                while (offset < incoming.size) {
                    val count = minOf(windowSize - windowFill, incoming.size - offset)
                    System.arraycopy(incoming, offset, window, windowFill, count)
                    windowFill += count
                    offset += count
                    if (windowFill == windowSize) {
                        activeVad.acceptWaveform(window)
                        windowFill = 0
                    }
                }
                drainStreamingUtterancesLocked(activeVad, out)
                expectedNextMs = segment.endMs
                out
            }
        }

        override suspend fun flush(): List<AudioPcmSegment> = withContext(ioDispatcher) {
            if (closed) return@withContext emptyList()
            vadMutex.withLock {
                if (closed) return@withLock emptyList()
                val activeVad = ensureVadLocked(vadModelPath, sampleRateHz, vadConfig)
                val out = mutableListOf<AudioPcmSegment>()
                drainRemainderAndFlushLocked(activeVad, out)
                out
            }
        }

        override suspend fun reset() {
            if (closed) return
            withContext(ioDispatcher) {
                vadMutex.withLock {
                    if (!closed) {
                        vad?.reset()
                        sessionOriginMs = null
                        expectedNextMs = null
                        windowFill = 0
                        history.clear()
                    }
                }
            }
        }

        override fun close() {
            // In-flight feed calls may still hold the VAD lock. State is discarded
            // with this session after they finish.
            closed = true
        }

        private fun drainRemainderAndFlushLocked(activeVad: Vad, out: MutableList<AudioPcmSegment>) {
            if (windowFill > 0) {
                java.util.Arrays.fill(window, windowFill, windowSize, 0f)
                activeVad.acceptWaveform(window)
                windowFill = 0
            }
            activeVad.flush()
            drainStreamingUtterancesLocked(activeVad, out)
            activeVad.reset()
            sessionOriginMs = null
            expectedNextMs = null
            history.clear()
        }

        private fun drainStreamingUtterancesLocked(activeVad: Vad, out: MutableList<AudioPcmSegment>) {
            val originMs = sessionOriginMs ?: return
            val padSamples = (VAD_EDGE_PADDING_MS * sampleRateHz) / 1000L
            while (!activeVad.empty()) {
                val speech = activeVad.front()
                activeVad.pop()
                if (speech.samples.isEmpty()) continue
                val rawDurationMs = (speech.samples.size * 1000L) / sampleRateHz
                if (rawDurationMs < vadConfig.minEmittedSpeechMs) continue

                val rawStart = speech.start.toLong()
                val rawEnd = rawStart + speech.samples.size.toLong()
                val paddedStart = (rawStart - padSamples).coerceAtLeast(history.startSample)
                val paddedEnd = (rawEnd + padSamples).coerceAtMost(history.endSample)
                val padded = if (rawStart >= history.startSample && paddedEnd > paddedStart) {
                    history.copyRange(paddedStart, paddedEnd)
                } else null
                val finalStartSample = if (padded != null) paddedStart else rawStart
                val finalSamples = padded ?: speech.samples
                val durationMs = (finalSamples.size * 1000L) / sampleRateHz
                val segStartMs = originMs + (finalStartSample * 1000L) / sampleRateHz
                out += AudioPcmSegment(
                    startMs = segStartMs.coerceAtLeast(0L),
                    endMs = segStartMs.coerceAtLeast(0L) + durationMs.coerceAtLeast(1L),
                    sampleRateHz = sampleRateHz,
                    channels = 1,
                    pcm16 = floatArrayToPcm16Le(finalSamples),
                )
            }
        }
    }

    override suspend fun release() {
        vadMutex.withLock {
            vad?.release()
            vad = null
            loadedVadPath = null
            loadedVadSampleRate = null
            loadedVadConfig = null
        }
        asrMutex.withLock {
            recognizer?.release()
            recognizer = null
            loadedAsrKey = null
            loadedLanguageHint = null
        }
    }

    private fun drainVadSegments(
        activeVad: Vad,
        sourceSegment: AudioPcmSegment,
        sourceSamples: FloatArray,
        minEmittedSpeechMs: Long,
        out: MutableList<AudioPcmSegment>,
    ) {
        val sampleRate = sourceSegment.sampleRateHz
        val padSamples = ((VAD_EDGE_PADDING_MS * sampleRate) / 1000L).toInt()
        while (!activeVad.empty()) {
            val speech = activeVad.front()
            activeVad.pop()
            if (speech.samples.isEmpty()) continue
            val rawDurationMs = (speech.samples.size * 1000L) / sampleRate
            if (rawDurationMs < minEmittedSpeechMs) continue

            val rawStartIdx = speech.start.toInt().coerceIn(0, sourceSamples.size)
            val rawEndIdx = (rawStartIdx + speech.samples.size).coerceIn(rawStartIdx, sourceSamples.size)
            val paddedStartIdx = (rawStartIdx - padSamples).coerceAtLeast(0)
            val paddedEndIdx = (rawEndIdx + padSamples).coerceAtMost(sourceSamples.size)
            if (paddedEndIdx <= paddedStartIdx) continue

            val paddedSlice = sourceSamples.copyOfRange(paddedStartIdx, paddedEndIdx)
            val startOffsetMs = (paddedStartIdx * 1000L) / sampleRate
            val durationMs = (paddedSlice.size * 1000L) / sampleRate
            val segStartMs = sourceSegment.startMs + startOffsetMs
            out += AudioPcmSegment(
                startMs = segStartMs,
                endMs = segStartMs + durationMs.coerceAtLeast(1L),
                sampleRateHz = sampleRate,
                channels = 1,
                pcm16 = floatArrayToPcm16Le(paddedSlice),
            )
        }
    }

    private fun ensureVadLocked(
        vadModelPath: String,
        sampleRateHz: Int,
        vadConfig: VadSessionConfig,
    ): Vad {
        val current = vad
        if (current != null &&
            loadedVadPath == vadModelPath &&
            loadedVadSampleRate == sampleRateHz &&
            loadedVadConfig == vadConfig
        ) {
            return current
        }
        current?.release()
        val modelConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = vadModelPath,
                threshold = vadConfig.threshold,
                minSilenceDuration = vadConfig.minSilenceDurationSec,
                minSpeechDuration = vadConfig.minSpeechDurationSec,
                windowSize = SILERO_VAD_WINDOW_SIZE,
                maxSpeechDuration = vadConfig.maxSpeechDurationSec,
            ),
            sampleRate = sampleRateHz,
            numThreads = 2,
            provider = "cpu",
            debug = false,
        )
        val created = Vad(assetManager = null, config = modelConfig)
        vad = created
        loadedVadPath = vadModelPath
        loadedVadSampleRate = sampleRateHz
        loadedVadConfig = vadConfig
        return created
    }

    private fun ensureRecognizerLocked(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        languageHint: String,
    ): OfflineRecognizer {
        val key = modelId to modelDir
        val current = recognizer
        if (current != null && loadedAsrKey == key && loadedLanguageHint == languageHint) {
            return current
        }
        current?.release()
        val config = buildRecognizerConfig(modelId, File(modelDir), languageHint)
        val created = OfflineRecognizer(assetManager = null, config = config)
        recognizer = created
        loadedAsrKey = key
        loadedLanguageHint = languageHint
        return created
    }

    private fun buildRecognizerConfig(
        modelId: OnDeviceAsrModelId,
        rootDir: File,
        languageHint: String,
    ): OfflineRecognizerConfig {
        val numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 3)
        val modelConfig = when (modelId) {
            OnDeviceAsrModelId.SENSE_VOICE_INT8 -> buildSenseVoiceConfig(rootDir, languageHint, numThreads)
            OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 -> buildParakeetConfig(rootDir, numThreads)
            OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8 -> buildParakeetTdtConfig(rootDir, numThreads)
            OnDeviceAsrModelId.FIRERED_ASR_CTC_ZH_EN_INT8 -> buildFireRedAsrCtcConfig(rootDir, numThreads)
            OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8 -> buildQwen3AsrConfig(rootDir, numThreads)
        }
        return OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search",
        )
    }

    private fun buildSenseVoiceConfig(
        rootDir: File,
        languageHint: String,
        numThreads: Int,
    ): OfflineModelConfig {
        val modelFile = requireFile(rootDir, "SenseVoice model") { name ->
            isModelWeightFile(name) && name.contains("model", ignoreCase = true)
        }
        val tokensFile = requireTokensFile(rootDir)
        return OfflineModelConfig(
            senseVoice = OfflineSenseVoiceModelConfig(
                model = modelFile.absolutePath,
                language = languageHint.ifBlank { "auto" },
                useInverseTextNormalization = true,
            ),
            tokens = tokensFile.absolutePath,
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun buildParakeetTdtConfig(
        rootDir: File,
        numThreads: Int,
    ): OfflineModelConfig {
        val encoder = requireFile(rootDir, "Parakeet TDT encoder") { name ->
            isModelWeightFile(name) && name.contains("encoder", ignoreCase = true)
        }
        val decoder = requireFile(rootDir, "Parakeet TDT decoder") { name ->
            isModelWeightFile(name) && name.contains("decoder", ignoreCase = true)
        }
        val joiner = requireFile(rootDir, "Parakeet TDT joiner") { name ->
            isModelWeightFile(name) && name.contains("joiner", ignoreCase = true)
        }
        val tokensFile = requireTokensFile(rootDir)
        return OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = encoder.absolutePath,
                decoder = decoder.absolutePath,
                joiner = joiner.absolutePath,
            ),
            tokens = tokensFile.absolutePath,
            modelType = "nemo_transducer",
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun buildFireRedAsrCtcConfig(
        rootDir: File,
        numThreads: Int,
    ): OfflineModelConfig {
        val modelFile = requireFile(rootDir, "FireRedASR CTC model") { name ->
            isModelWeightFile(name) && name.contains("model", ignoreCase = true)
        }
        val tokensFile = requireTokensFile(rootDir)
        return OfflineModelConfig(
            fireRedAsrCtc = OfflineFireRedAsrCtcModelConfig(
                model = modelFile.absolutePath,
            ),
            tokens = tokensFile.absolutePath,
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun buildQwen3AsrConfig(
        rootDir: File,
        numThreads: Int,
    ): OfflineModelConfig {
        val convFrontend = requireFile(rootDir, "Qwen3-ASR conv_frontend") { name ->
            isModelWeightFile(name) && name.contains("conv_frontend", ignoreCase = true)
        }
        val encoder = requireFile(rootDir, "Qwen3-ASR encoder") { name ->
            isModelWeightFile(name) && name.contains("encoder", ignoreCase = true)
        }
        val decoder = requireFile(rootDir, "Qwen3-ASR decoder") { name ->
            isModelWeightFile(name) && name.contains("decoder", ignoreCase = true)
        }
        val tokenizerDir = requireTokenizerDir(rootDir)
        return OfflineModelConfig(
            qwen3Asr = OfflineQwen3AsrModelConfig(
                convFrontend = convFrontend.absolutePath,
                encoder = encoder.absolutePath,
                decoder = decoder.absolutePath,
                tokenizer = tokenizerDir.absolutePath,
            ),
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun buildParakeetConfig(
        rootDir: File,
        numThreads: Int,
    ): OfflineModelConfig {
        val modelFile = requireFile(rootDir, "Parakeet NeMo CTC model") { name ->
            isModelWeightFile(name) && name.contains("model", ignoreCase = true)
        }
        val tokensFile = requireTokensFile(rootDir)
        return OfflineModelConfig(
            nemo = OfflineNemoEncDecCtcModelConfig(
                model = modelFile.absolutePath,
            ),
            tokens = tokensFile.absolutePath,
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun isModelWeightFile(name: String): Boolean =
        name.endsWith(".onnx", ignoreCase = true) || name.endsWith(".ort", ignoreCase = true)

    private fun requireTokensFile(rootDir: File): File =
        requireFile(rootDir, "tokens.txt") { name ->
            name.endsWith("tokens.txt", ignoreCase = true)
        }

    private fun requireTokenizerDir(rootDir: File): File {
        val tokenizerFile = findFile(rootDir) { name ->
            name.equals("tokenizer.json", ignoreCase = true) ||
                name.equals("vocab.json", ignoreCase = true) ||
                name.equals("tokenizer_config.json", ignoreCase = true)
        }
        return tokenizerFile?.parentFile
            ?: throw IllegalStateException("Tokenizer directory not found under ${rootDir.absolutePath}")
    }

    private fun requireFile(
        rootDir: File,
        label: String,
        predicate: (String) -> Boolean,
    ): File = findFile(rootDir, predicate)
        ?: throw IllegalStateException("$label not found under ${rootDir.absolutePath}")

    private fun findFile(rootDir: File, predicate: (String) -> Boolean): File? {
        if (!rootDir.exists()) return null
        return rootDir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith("._") }
            .sortedBy { it.name.length }
            .firstOrNull { predicate(it.name) }
    }

    private inline fun <T> runWithBackgroundPriority(block: () -> T): T {
        val previous = runCatching {
            val tid = android.os.Process.myTid()
            val prev = android.os.Process.getThreadPriority(tid)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            prev
        }.getOrNull()
        return try {
            block()
        } finally {
            if (previous != null) {
                runCatching { android.os.Process.setThreadPriority(previous) }
            }
        }
    }
}

private fun normalizeLanguageHint(raw: String): String {
    val trimmed = raw.trim().lowercase()
    return when {
        trimmed.isBlank() || trimmed == "auto" -> ""
        trimmed.startsWith("zh") -> "zh"
        trimmed.startsWith("ja") -> "ja"
        trimmed.startsWith("en") -> "en"
        trimmed.startsWith("ko") -> "ko"
        trimmed.startsWith("yue") -> "yue"
        else -> trimmed.substringBefore('-').substringBefore('_')
    }
}

internal fun sanitizeSherpaText(raw: String): String {
    val strippedTags = raw.replace(SHERPA_TAG_REGEX, " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    return strippedTags
}

internal fun pcm16LeToFloatArray(pcm16Le: ByteArray): FloatArray {
    val sampleCount = pcm16Le.size / 2
    val floats = FloatArray(sampleCount)
    for (i in 0 until sampleCount) {
        val lo = pcm16Le[i * 2].toInt() and 0xFF
        val hi = pcm16Le[i * 2 + 1].toInt()
        val sample = ((hi shl 8) or lo).toShort()
        floats[i] = sample / 32768.0f
    }
    return floats
}

internal fun floatArrayToPcm16Le(samples: FloatArray): ByteArray {
    val bytes = ByteArray(samples.size * 2)
    for (i in samples.indices) {
        val clamped = (samples[i].coerceIn(-1.0f, 1.0f) * 32767.0f).toInt().toShort()
        bytes[i * 2] = (clamped.toInt() and 0xFF).toByte()
        bytes[i * 2 + 1] = ((clamped.toInt() ushr 8) and 0xFF).toByte()
    }
    return bytes
}

private const val SILERO_VAD_WINDOW_SIZE = 512
private const val VAD_EDGE_PADDING_MS = 150L
private const val MIN_SPEECH_MS = 120L
private const val STREAM_DISCONTINUITY_MS = 500L
private const val STREAM_HISTORY_SECONDS = 20
private val SHERPA_TAG_REGEX = Regex("<\\|[^|]+\\|>")
private val WHITESPACE_REGEX = Regex("\\s+")
