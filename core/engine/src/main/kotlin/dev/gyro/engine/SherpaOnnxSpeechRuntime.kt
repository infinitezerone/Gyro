package dev.gyro.engine

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.TenVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.StreamingVadSession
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
class SherpaOnnxSpeechRuntime(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OnDeviceSpeechRuntime {

    private val mutex = Mutex()

    private var loadedVadPath: String? = null
    private var vad: Vad? = null

    private var loadedAsrKey: Pair<OnDeviceAsrModelId, String>? = null
    private var loadedLanguageHint: String? = null
    private var recognizer: OfflineRecognizer? = null

    override suspend fun detectSpeech(
        vadModelPath: String,
        segment: AudioPcmSegment,
    ): List<AudioPcmSegment> = withContext(ioDispatcher) {
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs || segment.sampleRateHz <= 0) {
            return@withContext emptyList()
        }
        mutex.withLock {
            val activeVad = ensureVadLocked(vadModelPath, segment.sampleRateHz)
            activeVad.reset()
            val floatSamples = pcm16LeToFloatArray(segment.pcm16)
            val result = mutableListOf<AudioPcmSegment>()
            val windowSize = if (isTenVadModel(vadModelPath)) TEN_VAD_WINDOW_SIZE else SILERO_VAD_WINDOW_SIZE

            var offset = 0
            val window = FloatArray(windowSize)
            while (offset < floatSamples.size) {
                val count = minOf(windowSize, floatSamples.size - offset)
                java.util.Arrays.fill(window, 0f)
                System.arraycopy(floatSamples, offset, window, 0, count)
                activeVad.acceptWaveform(window)
                drainVadSegments(activeVad, segment, floatSamples, result)
                offset += windowSize
            }
            activeVad.flush()
            drainVadSegments(activeVad, segment, floatSamples, result)
            activeVad.reset()
            result
        }
    }

    override suspend fun transcribe(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): String = withContext(ioDispatcher) {
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs || segment.sampleRateHz <= 0) {
            return@withContext ""
        }
        val normalizedLang = normalizeLanguageHint(languageHint)
        mutex.withLock {
            val activeRecognizer = ensureRecognizerLocked(modelId, modelDir, normalizedLang)
            val stream = activeRecognizer.createStream()
            try {
                stream.acceptWaveform(pcm16LeToFloatArray(segment.pcm16), segment.sampleRateHz)
                activeRecognizer.decode(stream)
                val rawText = activeRecognizer.getResult(stream).text
                sanitizeSherpaText(rawText)
            } finally {
                stream.release()
            }
        }
    }

    override suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int,
    ): StreamingVadSession = withContext(ioDispatcher) {
        mutex.withLock {
            val activeVad = ensureVadLocked(vadModelPath, sampleRateHz)
            activeVad.reset()
        }
        SherpaStreamingVadSession(
            vadModelPath = vadModelPath,
            sampleRateHz = sampleRateHz,
            windowSize = if (isTenVadModel(vadModelPath)) TEN_VAD_WINDOW_SIZE else SILERO_VAD_WINDOW_SIZE,
        )
    }

    private inner class SherpaStreamingVadSession(
        private val vadModelPath: String,
        private val sampleRateHz: Int,
        private val windowSize: Int,
    ) : StreamingVadSession {
        private var sessionOriginMs: Long? = null
        private var expectedNextMs: Long? = null
        private var remainder = FloatArray(0)
        private var history = FloatArray(0)
        private var historyBaseSample: Long = 0L
        private var closed = false

        override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> = withContext(ioDispatcher) {
            if (closed || segment.pcm16.isEmpty() || segment.endMs <= segment.startMs || segment.sampleRateHz <= 0) {
                return@withContext emptyList()
            }
            val incoming = pcm16LeToFloatArray(segment.pcm16)
            mutex.withLock {
                if (closed) return@withLock emptyList()
                val activeVad = ensureVadLocked(vadModelPath, sampleRateHz)
                val out = mutableListOf<AudioPcmSegment>()

                val prevExpected = expectedNextMs
                if (prevExpected != null && abs(segment.startMs - prevExpected) > STREAM_DISCONTINUITY_MS) {
                    drainRemainderAndFlushLocked(activeVad, out)
                }
                if (sessionOriginMs == null) {
                    sessionOriginMs = segment.startMs
                }
                appendHistoryLocked(incoming)

                val combined = concatFloats(remainder, incoming)
                var offset = 0
                val window = FloatArray(windowSize)
                while (offset + windowSize <= combined.size) {
                    System.arraycopy(combined, offset, window, 0, windowSize)
                    activeVad.acceptWaveform(window)
                    drainStreamingUtterancesLocked(activeVad, out)
                    offset += windowSize
                }
                remainder = if (offset < combined.size) {
                    combined.copyOfRange(offset, combined.size)
                } else {
                    FloatArray(0)
                }
                expectedNextMs = segment.endMs
                out
            }
        }

        override suspend fun flush(): List<AudioPcmSegment> = withContext(ioDispatcher) {
            if (closed) return@withContext emptyList()
            mutex.withLock {
                if (closed) return@withLock emptyList()
                val activeVad = ensureVadLocked(vadModelPath, sampleRateHz)
                val out = mutableListOf<AudioPcmSegment>()
                drainRemainderAndFlushLocked(activeVad, out)
                out
            }
        }

        override suspend fun reset() {
            if (closed) return
            withContext(ioDispatcher) {
                mutex.withLock {
                    if (!closed) {
                        vad?.reset()
                        sessionOriginMs = null
                        expectedNextMs = null
                        remainder = FloatArray(0)
                        history = FloatArray(0)
                        historyBaseSample = 0L
                    }
                }
            }
        }

        override fun close() {
            closed = true
            remainder = FloatArray(0)
            history = FloatArray(0)
            historyBaseSample = 0L
            sessionOriginMs = null
            expectedNextMs = null
        }

        private fun appendHistoryLocked(incoming: FloatArray) {
            val combined = concatFloats(history, incoming)
            val excess = combined.size - MAX_STREAM_HISTORY_SAMPLES
            if (excess > 0) {
                history = combined.copyOfRange(excess, combined.size)
                historyBaseSample += excess.toLong()
            } else {
                history = combined
            }
        }

        private fun drainRemainderAndFlushLocked(activeVad: Vad, out: MutableList<AudioPcmSegment>) {
            if (remainder.isNotEmpty()) {
                val window = FloatArray(windowSize)
                System.arraycopy(remainder, 0, window, 0, remainder.size)
                activeVad.acceptWaveform(window)
                remainder = FloatArray(0)
            }
            activeVad.flush()
            drainStreamingUtterancesLocked(activeVad, out)
            activeVad.reset()
            sessionOriginMs = null
            expectedNextMs = null
            history = FloatArray(0)
            historyBaseSample = 0L
        }

        private fun drainStreamingUtterancesLocked(activeVad: Vad, out: MutableList<AudioPcmSegment>) {
            val originMs = sessionOriginMs ?: return
            val padSamples = (VAD_EDGE_PADDING_MS * sampleRateHz) / 1000L
            while (!activeVad.empty()) {
                val speech = activeVad.front()
                activeVad.pop()
                if (speech.samples.isEmpty()) continue
                val rawDurationMs = (speech.samples.size * 1000L) / sampleRateHz
                if (rawDurationMs < MIN_SPEECH_MS) continue

                val rawStart = speech.start.toLong()
                val rawEnd = rawStart + speech.samples.size.toLong()
                val historyEnd = historyBaseSample + history.size.toLong()
                val (finalStartSample, finalSamples) = if (history.isNotEmpty() && rawStart >= historyBaseSample) {
                    val paddedStart = (rawStart - padSamples).coerceAtLeast(historyBaseSample)
                    val paddedEnd = (rawEnd + padSamples).coerceAtMost(historyEnd)
                    if (paddedEnd > paddedStart) {
                        val fromIdx = (paddedStart - historyBaseSample).toInt()
                        val toIdx = (paddedEnd - historyBaseSample).toInt()
                        paddedStart to history.copyOfRange(fromIdx, toIdx)
                    } else {
                        rawStart to speech.samples
                    }
                } else {
                    rawStart to speech.samples
                }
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
        mutex.withLock {
            vad?.release()
            vad = null
            loadedVadPath = null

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
        out: MutableList<AudioPcmSegment>,
    ) {
        val sampleRate = sourceSegment.sampleRateHz
        val padSamples = ((VAD_EDGE_PADDING_MS * sampleRate) / 1000L).toInt()
        while (!activeVad.empty()) {
            val speech = activeVad.front()
            activeVad.pop()
            if (speech.samples.isEmpty()) continue
            val rawDurationMs = (speech.samples.size * 1000L) / sampleRate
            if (rawDurationMs < MIN_SPEECH_MS) continue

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

    private fun ensureVadLocked(vadModelPath: String, sampleRateHz: Int): Vad {
        val current = vad
        if (current != null && loadedVadPath == vadModelPath) {
            return current
        }
        current?.release()
        val vadConfig = if (isTenVadModel(vadModelPath)) {
            VadModelConfig(
                tenVadModelConfig = TenVadModelConfig(
                    model = vadModelPath,
                    threshold = 0.38f,
                    minSilenceDuration = 0.40f,
                    minSpeechDuration = 0.20f,
                    windowSize = TEN_VAD_WINDOW_SIZE,
                    maxSpeechDuration = 15.0f,
                ),
                sampleRate = sampleRateHz,
                numThreads = 2,
                provider = "cpu",
                debug = false,
            )
        } else {
            VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadModelPath,
                    threshold = 0.38f,
                    minSilenceDuration = 0.40f,
                    minSpeechDuration = 0.20f,
                    windowSize = SILERO_VAD_WINDOW_SIZE,
                    maxSpeechDuration = 15.0f,
                ),
                sampleRate = sampleRateHz,
                numThreads = 2,
                provider = "cpu",
                debug = false,
            )
        }
        val created = Vad(assetManager = null, config = vadConfig)
        vad = created
        loadedVadPath = vadModelPath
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
        val numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val modelConfig = when (modelId) {
            OnDeviceAsrModelId.MOONSHINE_BASE_JA_INT8 -> buildMoonshineConfig(rootDir, numThreads)
            OnDeviceAsrModelId.WHISPER_TURBO_INT8 -> buildWhisperConfig(rootDir, languageHint, numThreads)
            OnDeviceAsrModelId.FUNASR_NANO_INT8 -> buildFunAsrNanoConfig(rootDir, languageHint, numThreads)
            OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8 -> buildQwen3AsrConfig(rootDir, numThreads)
            OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 -> buildParakeetConfig(rootDir, numThreads)
        }
        return OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search",
        )
    }

    private fun buildMoonshineConfig(
        rootDir: File,
        numThreads: Int,
    ): OfflineModelConfig {
        val encoder = requireFile(rootDir, "Moonshine encoder") { name ->
            isModelWeightFile(name) && name.contains("encoder", ignoreCase = true)
        }
        val mergedDecoder = requireFile(rootDir, "Moonshine decoder") { name ->
            isModelWeightFile(name) && name.contains("decoder", ignoreCase = true)
        }
        val tokensFile = requireTokensFile(rootDir)
        return OfflineModelConfig(
            moonshine = OfflineMoonshineModelConfig(
                encoder = encoder.absolutePath,
                mergedDecoder = mergedDecoder.absolutePath,
            ),
            tokens = tokensFile.absolutePath,
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun buildWhisperConfig(
        rootDir: File,
        languageHint: String,
        numThreads: Int,
    ): OfflineModelConfig {
        val encoder = requireFile(rootDir, "Whisper encoder") { name ->
            isModelWeightFile(name) && name.contains("encoder", ignoreCase = true)
        }
        val decoder = requireFile(rootDir, "Whisper decoder") { name ->
            isModelWeightFile(name) && name.contains("decoder", ignoreCase = true)
        }
        val tokensFile = requireTokensFile(rootDir)
        return OfflineModelConfig(
            whisper = OfflineWhisperModelConfig(
                encoder = encoder.absolutePath,
                decoder = decoder.absolutePath,
                language = languageHint,
                task = "transcribe",
            ),
            tokens = tokensFile.absolutePath,
            numThreads = numThreads,
            provider = "cpu",
            debug = false,
        )
    }

    private fun buildFunAsrNanoConfig(
        rootDir: File,
        languageHint: String,
        numThreads: Int,
    ): OfflineModelConfig {
        val encoderAdaptor = requireFile(rootDir, "FunASR-Nano encoder_adaptor") { name ->
            isModelWeightFile(name) && name.contains("encoder_adaptor", ignoreCase = true)
        }
        val llm = requireFile(rootDir, "FunASR-Nano llm") { name ->
            isModelWeightFile(name) && name.contains("llm", ignoreCase = true)
        }
        val embedding = requireFile(rootDir, "FunASR-Nano embedding") { name ->
            isModelWeightFile(name) && name.contains("embedding", ignoreCase = true)
        }
        val tokenizerDir = requireTokenizerDir(rootDir)
        return OfflineModelConfig(
            funasrNano = OfflineFunAsrNanoModelConfig(
                encoderAdaptor = encoderAdaptor.absolutePath,
                llm = llm.absolutePath,
                embedding = embedding.absolutePath,
                tokenizer = tokenizerDir.absolutePath,
                language = languageHint,
                itn = true,
            ),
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

private fun isTenVadModel(vadModelPath: String): Boolean =
    File(vadModelPath).name.contains("ten-vad", ignoreCase = true)

private fun concatFloats(a: FloatArray, b: FloatArray): FloatArray {
    if (a.isEmpty()) return b
    val out = FloatArray(a.size + b.size)
    System.arraycopy(a, 0, out, 0, a.size)
    System.arraycopy(b, 0, out, a.size, b.size)
    return out
}

private const val TEN_VAD_WINDOW_SIZE = 256
private const val SILERO_VAD_WINDOW_SIZE = 512
private const val VAD_EDGE_PADDING_MS = 150L
private const val MIN_SPEECH_MS = 180L
private const val STREAM_DISCONTINUITY_MS = 500L
private const val MAX_STREAM_HISTORY_SAMPLES = 16_000 * 20
private val SHERPA_TAG_REGEX = Regex("<\\|[^|]+\\|>")
private val WHITESPACE_REGEX = Regex("\\s+")
