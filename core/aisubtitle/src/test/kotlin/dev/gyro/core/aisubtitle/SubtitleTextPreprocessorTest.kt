package dev.gyro.core.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.engine.api.OnDeviceTranslationRuntime
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTextPreprocessorTest {

    @Test
    fun sanitizeAndClean_handleAsrNoiseAndModelArtifacts() {
        assertEquals("hello world", SubtitleTextPreprocessor.sanitizeOriginal("  hello   world "))
        assertEquals("你好", SubtitleTextPreprocessor.sanitizeOriginal("<|special|>你好"))
        assertEquals(
            "これは最初の字幕テストです。",
            SubtitleTextPreprocessor.sanitizeOriginal(
                "こ れ は 最 初 の 字 幕 テ ス ト で す 。 こ れ は 最 初",
            ),
        )
        assertEquals(
            "こんにちは。",
            SubtitleTextPreprocessor.sanitizeOriginal("こ ん に ち は 。 こ ん"),
        )
        assertEquals(
            "音声認識が正しく動いています。",
            SubtitleTextPreprocessor.sanitizeOriginal(
                "音 声 認 識 が 正 し く 動 い て い ま す 。 音 声 認 識",
            ),
        )
        assertEquals(
            "今日はとても良い天気ですね。今日は暑い日で",
            SubtitleTextPreprocessor.sanitizeOriginal(
                "今 日 は と て も 良 い 天 気 で す ね 。 今 日 は 暑 い 日 で",
            ),
        )
        assertEquals(
            "最後の文章まで表示されるか確認します。それは、私たちの",
            SubtitleTextPreprocessor.sanitizeOriginal(
                "最 後 の 文 章 ま で 表 示 さ れ る か 確 認 し ま す 。 そ れ は 、 私 た ち の",
            ),
        )
        assertEquals(
            "こんにちは。こんにちは",
            SubtitleTextPreprocessor.sanitizeOriginal("こんにちは。こんにちは"),
        )
        assertEquals("Hello world", SubtitleTextPreprocessor.sanitizeOriginal("Hello world"))
        assertEquals("2026 年", SubtitleTextPreprocessor.sanitizeOriginal("2026 年"))
        assertFalse(SubtitleTextPreprocessor.isTranslatable("[Music]"))
        assertFalse(SubtitleTextPreprocessor.isTranslatable("..."))
        assertTrue(SubtitleTextPreprocessor.isTranslatable("你好"))

        assertEquals("你好", SubtitleTextPreprocessor.cleanTranslation("翻译：\"你好\""))
        assertEquals("你好 世界", SubtitleTextPreprocessor.cleanTranslation("```\n你好\n世界\n```"))
    }

    @Test
    fun sanitizeMediaTitle_dropsMeaninglessTitlesAndKeepsRealOnes() {
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle(null))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("  "))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("video.mp4"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("download"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("123456"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("a1b2c3d4e5f6a7b8"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("550e8400-e29b-41d4-a716-446655440000"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("VID_20241220_123456.mp4"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("https://example.com/watch?v=1"))
        assertNull(SubtitleTextPreprocessor.sanitizeMediaTitle("fdclose://abc"))

        assertEquals("测试番剧", SubtitleTextPreprocessor.sanitizeMediaTitle("测试番剧"))
        assertEquals("Frieren - 04 [1080p]", SubtitleTextPreprocessor.sanitizeMediaTitle("Frieren - 04 [1080p].mkv"))
        assertEquals("葬送的芙莉莲 第4话", SubtitleTextPreprocessor.sanitizeMediaTitle("葬送的芙莉莲 第4话.mp4"))
    }

    @Test
    fun translateCues_skipsSoundCuesAndMergesBackByOriginalIndex() = runTest {
        var capturedMediaTitle: String? = null
        var capturedCues: List<LiveSubtitleCue> = emptyList()
        val engine = object : SubtitleTranslationEngine {
            override val id = "fake"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> = cues

            override suspend fun translateWithContext(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
                mediaTitle: String?,
            ): List<LiveSubtitleCue> {
                capturedCues = cues
                capturedMediaTitle = mediaTitle
                return cues.map { it.copy(translatedText = "译:${it.originalText}") }
            }
        }
        val cues = listOf(
            LiveSubtitleCue(0L, 1_000L, "[Music]"),
            LiveSubtitleCue(1_000L, 2_000L, "你好"),
        )

        val result = SubtitleTextPreprocessor.translateCues(
            translator = engine,
            cues = cues,
            contextHistory = emptyList(),
            targetLanguage = "zh-CN",
            mediaTitle = "测试番剧",
        )

        assertEquals(1, capturedCues.size)
        assertEquals("你好", capturedCues.first().originalText)
        assertEquals("测试番剧", capturedMediaTitle)
        assertNull(result[0].translatedText)
        assertEquals("译:你好", result[1].translatedText)

        SubtitleTextPreprocessor.translateCues(
            translator = engine,
            cues = cues,
            contextHistory = emptyList(),
            targetLanguage = "zh-CN",
            mediaTitle = "video.mp4",
        )
        assertNull(capturedMediaTitle)
    }

    @Test
    fun hyMt3Prompt_containsTemplateTitleContextAndParsesBatch() {
        assertEquals("中文", HyMt3Languages.chineseNameFor("zh-CN"))
        assertEquals("日语", HyMt3Languages.chineseNameFor("ja-JP"))
        assertEquals("custom", HyMt3Languages.chineseNameFor("custom"))

        val prompt = HyMt3PromptBuilder.buildSingle(
            sourceText = "こんにちは",
            targetLanguage = "中文",
            background = "作品标题：测试番剧\n前文台词：\n原文：前文\n译文：前文译",
        )
        assertTrue(prompt.startsWith("<｜hy_begin▁of▁sentence｜><｜hy_User｜>"))
        assertTrue(prompt.contains("作品标题：测试番剧"))
        assertTrue(prompt.contains("将以下文本翻译为中文"))
        assertTrue(prompt.endsWith("<｜hy_Assistant｜>"))
        assertEquals("", HyMt3PromptBuilder.buildBackground("video.mp4", emptyList()))

        val batch = HyMt3PromptBuilder.buildBatch(
            cues = listOf(
                LiveSubtitleCue(0L, 1_000L, "こんにちは"),
                LiveSubtitleCue(1_000L, 2_000L, "さようなら"),
            ),
            targetLanguage = "中文",
            background = null,
        )
        assertTrue(batch.contains("1. こんにちは"))
        assertTrue(batch.contains("2. さようなら"))

        val parsed = HyMt3PromptBuilder.parseBatch("1. 你好\n2. 再见", 2)
        assertEquals("你好", parsed[0])
        assertEquals("再见", parsed[1])
        assertEquals("你好", HyMt3PromptBuilder.cleanOutput("<｜hy_Assistant｜>\"你好\"<｜hy_place▁holder▁no▁2｜>"))
    }

    @Test
    fun onDeviceHyMt3Engine_usesRuntimeAndContextForSingleAndBatch() = runTest {
        val modelFile = File.createTempFile("hy_mt3_test", ".gguf").apply { deleteOnExit() }
        val modelManager = FakeTranslationModelManager(modelFile)
        val prompts = mutableListOf<String>()
        val runtime = object : OnDeviceTranslationRuntime {
            override fun isAvailable() = true
            override fun generate(
                modelPath: String,
                prompt: String,
                maxTokens: Int,
                temperature: Float,
                topP: Float,
                topK: Int,
                repeatPenalty: Float,
            ): String {
                prompts += prompt
                return if (prompt.contains("1. ")) "1. 你好\n2. 再见" else "你好"
            }

            override fun cancel() = Unit
            override fun release() = Unit
        }
        val settings = AiSubtitleSettings(
            enabled = true,
            backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            translationEnabled = true,
            translationBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            targetLanguage = "zh-CN",
            contextWindowLines = 3,
        )
        val engine = OnDeviceHyMt3TranslationEngine(
            runtime = runtime,
            modelManager = modelManager,
            settingsProvider = { settings },
        )
        assertTrue(engine.isAvailable())

        val single = engine.translateWithContext(
            cues = listOf(LiveSubtitleCue(0L, 1_000L, "こんにちは")),
            contextHistory = listOf(LiveSubtitleCue(-2_000L, -1_000L, "前文", "前文译")),
            targetLanguage = "zh-CN",
            mediaTitle = "测试番剧",
        )
        assertEquals("你好", single.single().translatedText)
        assertTrue(prompts.last().contains("作品标题：测试番剧"))
        assertTrue(prompts.last().contains("前文台词"))
        assertTrue(prompts.last().contains("中文"))

        val batch = engine.translateWithContext(
            cues = listOf(
                LiveSubtitleCue(0L, 1_000L, "こんにちは"),
                LiveSubtitleCue(1_000L, 2_000L, "さようなら"),
            ),
            contextHistory = emptyList(),
            targetLanguage = "zh-CN",
            mediaTitle = null,
        )
        assertEquals("你好", batch[0].translatedText)
        assertEquals("再见", batch[1].translatedText)
    }

    @Test
    fun localBatchReturnsPartialResultsWithoutBlockingOnMissingLines() = runTest {
        val modelFile = File.createTempFile("hy_mt3_partial", ".gguf").apply { deleteOnExit() }
        var calls = 0
        val runtime = object : OnDeviceTranslationRuntime {
            override fun generate(
                modelPath: String,
                prompt: String,
                maxTokens: Int,
                temperature: Float,
                topP: Float,
                topK: Int,
                repeatPenalty: Float,
            ): String {
                calls++
                return "1. 你好"
            }
            override fun cancel() = Unit
            override fun release() = Unit
        }
        val engine = OnDeviceHyMt3TranslationEngine(
            runtime, FakeTranslationModelManager(modelFile),
            { AiSubtitleSettings(translationEnabled = true, translationBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL) },
        )
        val result = engine.translate(
            listOf(LiveSubtitleCue(0, 1000, "hello"), LiveSubtitleCue(1000, 2000, "goodbye")),
            emptyList(), "zh",
        )
        assertEquals(1, calls)
        assertEquals("你好", result[0].translatedText)
        assertEquals(null, result[1].translatedText)
    }

    @Test
    fun localBackgroundKeepsRecentHistoryWithinBudget() {
        val history = (0..9).map { LiveSubtitleCue(it * 1000L, (it + 1) * 1000L, "source$it " + "a".repeat(150), "译".repeat(150)) }
        val background = HyMt3PromptBuilder.buildBackground("A title", history)
        assertTrue(background.length <= 500)
        assertTrue(background.contains("source9"))
        assertFalse(background.contains("source0"))
    }

    @Test
    fun onDeviceHyMt3Engine_usesRollingTurnWhenSupportedAndForwardsReset() = runTest {
        val modelFile = File.createTempFile("hy_mt3_rolling", ".gguf").apply { deleteOnExit() }
        var turnCalls = 0
        var resetCalls = 0
        var lastSystemPrompt = ""
        var lastUserTurn = ""
        val runtime = object : OnDeviceTranslationRuntime {
            override fun generate(
                modelPath: String,
                prompt: String,
                maxTokens: Int,
                temperature: Float,
                topP: Float,
                topK: Int,
                repeatPenalty: Float,
            ): String = error("generate() should not be called when rolling session is supported")

            override fun supportsRollingSession(): Boolean = true

            override fun generateTurn(
                modelPath: String,
                systemPrompt: String,
                userTurn: String,
                maxTokens: Int,
                repeatPenalty: Float,
            ): String {
                turnCalls++
                lastSystemPrompt = systemPrompt
                lastUserTurn = userTurn
                return "随时可以重启"
            }

            override fun resetSession() {
                resetCalls++
            }

            override fun cancel() = Unit
            override fun release() = Unit
        }
        val engine = OnDeviceHyMt3TranslationEngine(
            runtime = runtime,
            modelManager = FakeTranslationModelManager(modelFile),
            settingsProvider = {
                AiSubtitleSettings(
                    translationEnabled = true,
                    translationBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                    targetLanguage = "zh-CN",
                )
            },
        )

        val result = engine.translateWithContext(
            cues = listOf(LiveSubtitleCue(0L, 1_500L, "いつでも再会できますね")),
            contextHistory = emptyList(),
            targetLanguage = "zh-CN",
            mediaTitle = "ignored",
        )
        assertEquals(1, turnCalls)
        assertEquals("随时可以重启", result.single().translatedText)
        assertTrue(lastSystemPrompt.contains("将以下文本翻译为中文"))
        assertTrue(lastUserTurn.contains("いつでも再会できますね"))

        engine.resetSession()
        assertEquals(1, resetCalls)
    }

    private class FakeTranslationModelManager(
        private val modelFile: File,
    ) : AiSubtitleModelManager {
        override val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>> =
            MutableStateFlow(emptyMap())
        override val translationModelStates: StateFlow<Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>> =
            MutableStateFlow(
                mapOf(
                    OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT to
                        OnDeviceModelInstallState.Installed(modelFile.length()),
                ),
            )
        override val sileroVadInstalled: StateFlow<Boolean> = MutableStateFlow(false)

        override fun resolveInstalledModelDir(id: OnDeviceAsrModelId): File? = null
        override fun resolveInstalledTranslationModel(id: OnDeviceTranslationModelId): File? = modelFile
        override fun resolveSileroVadFile(): File? = null
        override suspend fun downloadSileroVad(): Result<File> = Result.failure(UnsupportedOperationException())
        override suspend fun downloadModel(id: OnDeviceAsrModelId): Result<File> =
            Result.failure(UnsupportedOperationException())
        override fun enqueueModelDownload(id: OnDeviceAsrModelId) = Unit
        override fun cancelDownload(id: OnDeviceAsrModelId) = Unit
        override suspend fun importLocalArchive(id: OnDeviceAsrModelId, archiveStream: InputStream): Result<File> =
            Result.failure(UnsupportedOperationException())
        override suspend fun deleteModel(id: OnDeviceAsrModelId): Long = 0L
        override suspend fun downloadTranslationModel(id: OnDeviceTranslationModelId): Result<File> =
            Result.success(modelFile)
        override fun enqueueTranslationModelDownload(id: OnDeviceTranslationModelId) = Unit
        override fun cancelTranslationDownload(id: OnDeviceTranslationModelId) = Unit
        override suspend fun importLocalTranslationModel(
            id: OnDeviceTranslationModelId,
            fileStream: InputStream,
        ): Result<File> = Result.success(modelFile)
        override suspend fun deleteTranslationModel(id: OnDeviceTranslationModelId): Long = 0L
        override fun hasActiveDownloads(): Boolean = false
        override fun cancelAllDownloads() = Unit
        override suspend fun clearAll(): Long = 0L
        override suspend fun measureUsage(): Pair<Long, Int> = 0L to 0
    }
}
