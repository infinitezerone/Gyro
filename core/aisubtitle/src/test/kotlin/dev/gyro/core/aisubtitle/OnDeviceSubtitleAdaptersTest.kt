package dev.gyro.core.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.OnDeviceTranscriptionResult
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceSubtitleAdaptersTest {

    private class FakeSpeechRuntime(
        var vadResult: List<AudioPcmSegment> = emptyList(),
        var vadError: Throwable? = null,
        var transcribeResult: String = "",
        var detailedResult: OnDeviceTranscriptionResult? = null,
    ) : OnDeviceSpeechRuntime {
        var lastVadPath: String? = null
        var lastModelId: OnDeviceAsrModelId? = null
        var lastModelDir: String? = null
        var lastLanguageHint: String? = null

        override suspend fun detectSpeech(
            vadModelPath: String,
            segment: AudioPcmSegment,
        ): List<AudioPcmSegment> {
            lastVadPath = vadModelPath
            vadError?.let { throw it }
            return vadResult
        }

        override suspend fun transcribe(
            modelId: OnDeviceAsrModelId,
            modelDir: String,
            segment: AudioPcmSegment,
            languageHint: String,
        ): String {
            lastModelId = modelId
            lastModelDir = modelDir
            lastLanguageHint = languageHint
            return transcribeResult
        }

        override suspend fun transcribeDetailed(
            modelId: OnDeviceAsrModelId,
            modelDir: String,
            segment: AudioPcmSegment,
            languageHint: String,
        ): OnDeviceTranscriptionResult {
            lastModelId = modelId
            lastModelDir = modelDir
            lastLanguageHint = languageHint
            return detailedResult ?: OnDeviceTranscriptionResult(text = transcribeResult)
        }

        override suspend fun release() = Unit
    }

    private class FakeModelManager(
        private val vadFile: File? = null,
        private val modelDirs: Map<OnDeviceAsrModelId, File> = emptyMap(),
    ) : AiSubtitleModelManager {
        override val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>> =
            MutableStateFlow(emptyMap())
        override val translationModelStates: StateFlow<Map<dev.gyro.core.model.OnDeviceTranslationModelId, OnDeviceModelInstallState>> =
            MutableStateFlow(emptyMap())
        override val sileroVadInstalled: StateFlow<Boolean> =
            MutableStateFlow(vadFile != null)

        override fun resolveInstalledModelDir(id: OnDeviceAsrModelId): File? = modelDirs[id]
        override fun resolveInstalledTranslationModel(id: dev.gyro.core.model.OnDeviceTranslationModelId): File? = null
        override fun resolveSileroVadFile(): File? = vadFile
        override suspend fun downloadSileroVad(): Result<File> = error("unused")
        override suspend fun downloadModel(id: OnDeviceAsrModelId): Result<File> = error("unused")
        override fun enqueueModelDownload(id: OnDeviceAsrModelId) = Unit
        override fun cancelDownload(id: OnDeviceAsrModelId) = Unit
        override suspend fun importLocalArchive(id: OnDeviceAsrModelId, archiveStream: java.io.InputStream): Result<File> = error("unused")
        override suspend fun deleteModel(id: OnDeviceAsrModelId): Long = 0L
        override suspend fun downloadTranslationModel(id: dev.gyro.core.model.OnDeviceTranslationModelId): Result<File> = error("unused")
        override fun enqueueTranslationModelDownload(id: dev.gyro.core.model.OnDeviceTranslationModelId) = Unit
        override fun cancelTranslationDownload(id: dev.gyro.core.model.OnDeviceTranslationModelId) = Unit
        override suspend fun importLocalTranslationModel(id: dev.gyro.core.model.OnDeviceTranslationModelId, fileStream: java.io.InputStream): Result<File> = error("unused")
        override suspend fun deleteTranslationModel(id: dev.gyro.core.model.OnDeviceTranslationModelId): Long = 0L
        override fun hasActiveDownloads(): Boolean = false
        override fun cancelAllDownloads() = Unit
        override suspend fun clearAll(): Long = 0L
        override suspend fun measureUsage(): Pair<Long, Int> = 0L to 0
    }

    private fun sampleSegment(startMs: Long = 1_000L, endMs: Long = 3_000L) = AudioPcmSegment(
        startMs = startMs,
        endMs = endMs,
        sampleRateHz = 16_000,
        channels = 1,
        pcm16 = ByteArray(640) { 1 },
    )

    @Test
    fun `SileroWithFallbackVad uses Silero runtime when enabled and model installed`() = runTest {
        val sileroSpan = sampleSegment(1_200L, 2_500L)
        val runtime = FakeSpeechRuntime(vadResult = listOf(sileroSpan))
        val vadFile = File("/tmp/silero_vad_v5.onnx")
        val fallback = object : SpeechActivityDetector {
            override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> =
                error("Fallback should not be called")
        }

        val vad = SileroWithFallbackVad(
            runtime = runtime,
            modelManager = FakeModelManager(vadFile = vadFile),
            fallbackVad = fallback,
            settingsProvider = { AiSubtitleSettings(useSileroVad = true) },
        )

        val spans = vad.detectSpeechSpans(sampleSegment())
        assertEquals(listOf(sileroSpan), spans)
        assertEquals(vadFile.absolutePath, runtime.lastVadPath)
    }

    @Test
    fun `SileroWithFallbackVad falls back when Silero runtime throws or disabled`() = runTest {
        val input = sampleSegment()
        val fallbackSpan = sampleSegment(1_000L, 1_500L)
        val logs = mutableListOf<String>()
        val fallback = object : SpeechActivityDetector {
            override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> =
                listOf(fallbackSpan)
        }

        val throwingRuntime = FakeSpeechRuntime(vadError = IllegalStateException("corrupt model"))
        val vadWithError = SileroWithFallbackVad(
            runtime = throwingRuntime,
            modelManager = FakeModelManager(vadFile = File("/tmp/silero.onnx")),
            fallbackVad = fallback,
            settingsProvider = { AiSubtitleSettings(useSileroVad = true) },
            onLog = logs::add,
        )
        assertEquals(listOf(fallbackSpan), vadWithError.detectSpeechSpans(input))
        assertEquals(listOf(fallbackSpan), vadWithError.detectSpeechSpans(input))
        assertEquals(
            1,
            logs.count {
                it.contains("event=vad_fallback from=silero to=energy reason=inference_failed") &&
                    it.contains("error=IllegalStateException")
            },
        )
        assertFalse(logs.any { it.contains("corrupt model") || it.contains("/tmp/silero.onnx") })

        val vadDisabled = SileroWithFallbackVad(
            runtime = FakeSpeechRuntime(),
            modelManager = FakeModelManager(vadFile = File("/tmp/silero.onnx")),
            fallbackVad = fallback,
            settingsProvider = { AiSubtitleSettings(useSileroVad = false) },
            onLog = logs::add,
        )
        assertEquals(listOf(fallbackSpan), vadDisabled.detectSpeechSpans(input))
        assertTrue(logs.any { it.contains("event=vad_fallback from=silero to=energy reason=disabled") })
    }

    @Test
    fun `SileroStreamingVadFactory reports precise unavailability without leaking model path`() = runTest {
        val logs = mutableListOf<String>()
        val vadFile = File("/tmp/private/silero_vad.onnx")

        val runtimeMissing = SileroStreamingVadFactory(
            runtime = null,
            modelManager = FakeModelManager(vadFile = vadFile),
            settingsProvider = { AiSubtitleSettings(useSileroVad = true) },
            onLog = logs::add,
        )
        assertEquals("silero", runtimeMissing.id)
        assertEquals(null, runtimeMissing.openSession())
        assertTrue(logs.any { it.contains("event=vad_unavailable vad=silero reason=runtime_unavailable") })

        val modelMissing = SileroStreamingVadFactory(
            runtime = FakeSpeechRuntime(),
            modelManager = FakeModelManager(vadFile = null),
            settingsProvider = { AiSubtitleSettings(useSileroVad = true) },
            onLog = logs::add,
        )
        assertEquals(null, modelMissing.openSession())
        assertTrue(logs.any { it.contains("event=vad_unavailable vad=silero reason=model_missing") })

        val openFailed = SileroStreamingVadFactory(
            runtime = FakeSpeechRuntime(),
            modelManager = FakeModelManager(vadFile = vadFile),
            settingsProvider = { AiSubtitleSettings(useSileroVad = true) },
            onLog = logs::add,
        )
        assertEquals(null, openFailed.openSession())
        assertTrue(logs.any { it.contains("event=vad_unavailable vad=silero reason=open_failed") })
        assertTrue(logs.none { it.contains("private/silero_vad.onnx") })
    }

    @Test
    fun `OnDeviceSherpaTranscriptionEngine reports availability and transcribes`() = runTest {
        val modelDir = File("/tmp/models/sense_voice")
        val runtime = FakeSpeechRuntime(transcribeResult = "こんにちは世界")
        val manager = FakeModelManager(
            modelDirs = mapOf(OnDeviceAsrModelId.SENSE_VOICE_INT8 to modelDir),
        )
        var selectedModel = OnDeviceAsrModelId.SENSE_VOICE_INT8

        val engine = OnDeviceSherpaTranscriptionEngine(
            runtime = runtime,
            modelManager = manager,
            settingsProvider = {
                AiSubtitleSettings(
                    backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                    localModelId = selectedModel,
                )
            },
        )

        assertEquals(AiSubtitleBackendKind.ON_DEVICE_LOCAL, engine.backendKind)
        assertTrue(engine.isAvailable())

        val cues = engine.transcribe(sampleSegment(5_000L, 7_500L), "ja")
        assertEquals(1, cues.size)
        assertEquals("こんにちは世界", cues[0].originalText)
        assertEquals(5_000L, cues[0].startMs)
        assertEquals(7_500L, cues[0].endMs)
        assertEquals(OnDeviceAsrModelId.SENSE_VOICE_INT8, runtime.lastModelId)
        assertEquals(modelDir.absolutePath, runtime.lastModelDir)
        assertEquals("ja", runtime.lastLanguageHint)

        selectedModel = OnDeviceAsrModelId.FIRERED_ASR_CTC_ZH_EN_INT8
        assertFalse(engine.isAvailable())
    }

    @Test
    fun `Parakeet TDT splits cues on token timestamp pauses`() = runTest {
        val modelDir = File("/tmp/models/parakeet")
        val runtime = FakeSpeechRuntime(
            detailedResult = OnDeviceTranscriptionResult(
                text = "おはようございます 今日はいい天気",
                tokens = listOf("▁お", "はよう", "ございます", "▁今日", "はいい", "天気"),
                timestampsSec = listOf(0.20f, 0.35f, 0.55f, 1.40f, 1.60f, 1.85f),
            ),
        )
        val manager = FakeModelManager(
            modelDirs = mapOf(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 to modelDir),
        )
        val engine = OnDeviceSherpaTranscriptionEngine(
            runtime = runtime,
            modelManager = manager,
            settingsProvider = {
                AiSubtitleSettings(
                    backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                    localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
                )
            },
        )

        val cues = engine.transcribe(sampleSegment(10_000L, 13_000L), "ja")
        assertEquals(2, cues.size)
        assertEquals("おはようございます", cues[0].originalText)
        assertEquals(10_200L, cues[0].startMs)
        assertEquals(11_400L, cues[0].endMs)
        assertEquals("今日はいい天気", cues[1].originalText)
        assertEquals(11_400L, cues[1].startMs)
        assertEquals(12_200L, cues[1].endMs)
    }

    @Test
    fun `Parakeet TDT falls back to single cue when timestamps are missing or all zero`() = runTest {
        val modelDir = File("/tmp/models/parakeet")
        val runtime = FakeSpeechRuntime(
            detailedResult = OnDeviceTranscriptionResult(
                text = "テスト文です",
                tokens = listOf("テスト", "文です"),
                timestampsSec = listOf(0f, 0f),
            ),
        )
        val engine = OnDeviceSherpaTranscriptionEngine(
            runtime = runtime,
            modelManager = FakeModelManager(modelDirs = mapOf(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 to modelDir)),
            settingsProvider = { AiSubtitleSettings(localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8) },
        )

        val cues = engine.transcribe(sampleSegment(2_000L, 4_000L), "ja")
        assertEquals(1, cues.size)
        assertEquals("テスト文です", cues[0].originalText)
        assertEquals(2_000L, cues[0].startMs)
        assertEquals(4_000L, cues[0].endMs)
    }

    @Test
    fun `Qwen3-ASR keeps single cue even when timestamps are present`() = runTest {
        val modelDir = File("/tmp/models/qwen3_asr")
        val runtime = FakeSpeechRuntime(
            detailedResult = OnDeviceTranscriptionResult(
                text = "こんにちは。元気ですか。",
                tokens = listOf("こん", "にちは。", "元気", "ですか。"),
                timestampsSec = listOf(0.10f, 0.30f, 1.20f, 1.50f),
            ),
        )
        val engine = OnDeviceSherpaTranscriptionEngine(
            runtime = runtime,
            modelManager = FakeModelManager(modelDirs = mapOf(OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8 to modelDir)),
            settingsProvider = { AiSubtitleSettings(localModelId = OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8) },
        )

        val cues = engine.transcribe(sampleSegment(1_000L, 4_000L), "ja")
        assertEquals(1, cues.size)
        assertEquals("こんにちは。元気ですか。", cues[0].originalText)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(4_000L, cues[0].endMs)
    }

    @Test
    fun `Parakeet TDT attaches lone punctuation after pause to previous cue`() = runTest {
        val modelDir = File("/tmp/models/parakeet")
        val runtime = FakeSpeechRuntime(
            detailedResult = OnDeviceTranscriptionResult(
                text = "もうやめる。",
                tokens = listOf("もう", "やめる", "。"),
                timestampsSec = listOf(0.10f, 0.40f, 1.30f),
            ),
        )
        val engine = OnDeviceSherpaTranscriptionEngine(
            runtime = runtime,
            modelManager = FakeModelManager(modelDirs = mapOf(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 to modelDir)),
            settingsProvider = { AiSubtitleSettings(localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8) },
        )

        val cues = engine.transcribe(sampleSegment(1_000L, 3_000L), "ja")
        assertEquals(1, cues.size)
        assertEquals("もうやめる。", cues[0].originalText)
    }

    @Test
    fun `Parakeet TDT avoids splitting before Japanese particle or after short lead-in`() = runTest {
        val modelDir = File("/tmp/models/parakeet")
        val particleRuntime = FakeSpeechRuntime(
            detailedResult = OnDeviceTranscriptionResult(
                text = "助けたいならfxを教えるんじゃなくて",
                tokens = listOf("助け", "たい", "ならfx", "を", "教える", "んじゃなくて"),
                timestampsSec = listOf(0.10f, 0.30f, 0.50f, 1.35f, 1.55f, 1.85f),
            ),
        )
        val particleEngine = OnDeviceSherpaTranscriptionEngine(
            runtime = particleRuntime,
            modelManager = FakeModelManager(modelDirs = mapOf(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 to modelDir)),
            settingsProvider = { AiSubtitleSettings(localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8) },
        )
        val particleCues = particleEngine.transcribe(sampleSegment(0L, 3_000L), "ja")
        assertEquals(1, particleCues.size)
        assertEquals("助けたいならfxを教えるんじゃなくて", particleCues[0].originalText)

        val shortLeadRuntime = FakeSpeechRuntime(
            detailedResult = OnDeviceTranscriptionResult(
                text = "いやそんな",
                tokens = listOf("いや", "そんな"),
                timestampsSec = listOf(0.10f, 0.90f),
            ),
        )
        val shortLeadEngine = OnDeviceSherpaTranscriptionEngine(
            runtime = shortLeadRuntime,
            modelManager = FakeModelManager(modelDirs = mapOf(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 to modelDir)),
            settingsProvider = { AiSubtitleSettings(localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8) },
        )
        val shortCues = shortLeadEngine.transcribe(sampleSegment(0L, 2_000L), "ja")
        assertEquals(1, shortCues.size)
        assertEquals("いやそんな", shortCues[0].originalText)
    }
}
