package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.network.aisubtitle.OpenAiTranscriptionClient
import dev.gyro.core.network.aisubtitle.OpenAiTranslationClient
import dev.gyro.engine.api.PlayerEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * 应用级 AI 实时字幕会话控制器，连接 [LiveSubtitleOrchestrator]、底层音频抽取器、
 * 云端/端侧识别与翻译引擎以及持久化设置。
 */
@Singleton
class AiSubtitleSessionController internal constructor(
    audioFeeder: LookaheadAudioFeeder,
    vad: SpeechActivityDetector,
    private val transcriptionEngine: SpeechTranscriptionEngine,
    private val translationEngine: SubtitleTranslationEngine?,
    scope: CoroutineScope,
    workerDispatcher: CoroutineDispatcher,
    private val transcriptionClient: OpenAiTranscriptionClient? = null,
    private val onLog: (String) -> Unit = {},
) {

    @Inject
    constructor(
        playerEngine: PlayerEngine,
        transcriptionClient: OpenAiTranscriptionClient,
        translationClient: OpenAiTranslationClient,
        settingsRepository: SettingsRepository,
        @ApplicationScope appScope: CoroutineScope,
        @Dispatcher(GyroDispatchers.IO) workerDispatcher: CoroutineDispatcher,
    ) : this(
        audioFeeder = playerEngine.audioPcmExtractor
            ?.let { EngineLookaheadAudioFeeder(it) }
            ?: NoOpLookaheadAudioFeeder,
        vad = EnergyThresholdVad(),
        transcriptionEngine = OpenAiCompatibleTranscriptionEngine(transcriptionClient) {
            settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings()
        },
        translationEngine = OpenAiCompatibleTranslationEngine(translationClient) {
            settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings()
        },
        scope = appScope,
        workerDispatcher = workerDispatcher,
        transcriptionClient = transcriptionClient,
        onLog = { msg -> runCatching { android.util.Log.i("Gyro/AiSubtitle", msg) } },
    )

    private object NoOpLookaheadAudioFeeder : LookaheadAudioFeeder {
        override suspend fun readSegment(
            mediaUri: String,
            audioTrackIndex: Int?,
            fromMs: Long,
            maxDurationMs: Long,
        ): AudioPcmSegment? = null
    }

    private data class SessionKey(
        val mediaUri: String,
        val audioTrackIndex: Int?,
        val backendKind: AiSubtitleBackendKind,
        val asrBaseUrl: String,
        val asrApiKey: String,
        val asrModel: String,
        val translationEnabled: Boolean,
        val translationBaseUrl: String,
        val translationApiKey: String,
        val translationModel: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val lookaheadWindowMs: Long,
        val chunkDurationMs: Long,
        val contextWindowLines: Int,
    )

    private val orchestrator = LiveSubtitleOrchestrator(
        audioFeeder = audioFeeder,
        vad = vad,
        scope = scope,
        workerDispatcher = workerDispatcher,
        onLog = onLog,
    )

    @Volatile
    private var activeKey: SessionKey? = null

    val state: StateFlow<AiSubtitleSessionState>
        get() = orchestrator.state

    fun syncPlayback(
        mediaUri: String?,
        audioTrackIndex: Int?,
        positionMs: Long,
        isActivePlayback: Boolean,
        settings: AiSubtitleSettings,
    ) {
        val clean = settings.sanitized()
        if (!clean.enabled || !isActivePlayback || mediaUri.isNullOrBlank()) {
            if (activeKey != null) {
                stop()
            }
            return
        }

        val nextKey = SessionKey(
            mediaUri = mediaUri,
            audioTrackIndex = audioTrackIndex,
            backendKind = clean.backendKind,
            asrBaseUrl = clean.asrBaseUrl,
            asrApiKey = clean.asrApiKey,
            asrModel = clean.asrModel,
            translationEnabled = clean.translationEnabled,
            translationBaseUrl = clean.effectiveTranslationBaseUrl,
            translationApiKey = clean.effectiveTranslationApiKey,
            translationModel = clean.translationModel,
            sourceLanguage = clean.sourceLanguage,
            targetLanguage = clean.targetLanguage,
            lookaheadWindowMs = clean.lookaheadWindowMs,
            chunkDurationMs = clean.chunkDurationMs,
            contextWindowLines = clean.contextWindowLines,
        )

        if (activeKey != nextKey) {
            activeKey = nextKey
            onLog("session start uri=$mediaUri track=$audioTrackIndex model=${clean.asrModel} pos=${positionMs}ms")
            orchestrator.start(
                mediaUri = mediaUri,
                transcriptionEngine = transcriptionEngine,
                translationEngine = translationEngine,
                config = clean.toRuntimeConfig(),
                audioTrackIndex = audioTrackIndex,
                initialPositionMs = positionMs,
            )
        } else {
            orchestrator.onPlaybackPositionChanged(positionMs)
        }
    }

    fun onSeek(positionMs: Long) {
        if (activeKey != null) {
            orchestrator.onSeek(positionMs)
        }
    }

    fun exportSrt(bilingual: Boolean = true): String =
        orchestrator.exportSrt(bilingual = bilingual)

    suspend fun testConnection(baseUrl: String, apiKey: String): Result<Int> =
        transcriptionClient?.testConnection(baseUrl, apiKey)
            ?: Result.failure(IllegalStateException("OpenAI transcription client is unavailable"))

    fun stop() {
        activeKey = null
        orchestrator.stop()
    }
}
