package dev.gyro.core.domain.aisubtitle

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.core.network.aisubtitle.OpenAiTranscriptionClient
import dev.gyro.core.network.aisubtitle.OpenAiTranslationClient
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.PlayerEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 应用级 AI 实时字幕会话控制器，连接 [LiveSubtitleOrchestrator]、底层音频抽取器、
 * 云端/端侧识别与翻译引擎以及持久化设置。
 */
@Singleton
class AiSubtitleSessionController internal constructor(
    audioFeeder: LookaheadAudioFeeder,
    vad: SpeechActivityDetector,
    private val cloudTranscriptionEngine: SpeechTranscriptionEngine,
    private val onDeviceTranscriptionEngine: SpeechTranscriptionEngine,
    private val translationEngine: SubtitleTranslationEngine?,
    private val onDeviceTranslationEngine: SubtitleTranslationEngine? = null,
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher,
    private val transcriptionClient: OpenAiTranscriptionClient? = null,
    private val modelManager: AiSubtitleModelManager? = null,
    private val onDeviceSpeechRuntime: OnDeviceSpeechRuntime? = null,
    private val trackPublisher: LiveSubtitleTrackPublisher? = null,
    private val streamFactory: LookaheadAudioStreamFactory? = null,
    private val streamingVadFactory: StreamingVadFactory? = null,
    private val onLog: (String) -> Unit = {},
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        playerEngine: PlayerEngine,
        transcriptionClient: OpenAiTranscriptionClient,
        translationClient: OpenAiTranslationClient,
        settingsRepository: SettingsRepository,
        modelManager: AiSubtitleModelManager,
        @ApplicationScope appScope: CoroutineScope,
        @Dispatcher(GyroDispatchers.IO) workerDispatcher: CoroutineDispatcher,
    ) : this(
        audioFeeder = playerEngine.audioPcmExtractor
            ?.let { extractor ->
                EngineLookaheadAudioFeeder(extractor) { playerEngine.activeHttpHeaderFields }
            }
            ?: NoOpLookaheadAudioFeeder,
        vad = SileroWithFallbackVad(
            runtime = playerEngine.onDeviceSpeechRuntime,
            modelManager = modelManager,
            fallbackVad = EnergyThresholdVad(),
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
            onLog = ::androidSubtitleLog,
        ),
        cloudTranscriptionEngine = OpenAiCompatibleTranscriptionEngine(transcriptionClient) {
            settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings()
        },
        onDeviceTranscriptionEngine = OnDeviceSherpaTranscriptionEngine(
            runtime = playerEngine.onDeviceSpeechRuntime,
            modelManager = modelManager,
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
        ),
        translationEngine = OpenAiCompatibleTranslationEngine(translationClient) {
            settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings()
        },
        onDeviceTranslationEngine = OnDeviceHyMt3TranslationEngine(
            runtime = playerEngine.onDeviceTranslationRuntime,
            modelManager = modelManager,
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
            onLog = { msg -> android.util.Log.w("Gyro/AiSubtitle", msg) },
        ),
        scope = appScope,
        workerDispatcher = workerDispatcher,
        transcriptionClient = transcriptionClient,
        modelManager = modelManager,
        onDeviceSpeechRuntime = playerEngine.onDeviceSpeechRuntime,
        trackPublisher = LiveSubtitleTrackPublisher(
            cacheRootDir = context.cacheDir,
            trackController = playerEngine.trackManager,
        ),
        streamFactory = playerEngine.audioPcmStreamFactory?.let { factory ->
            EngineLookaheadAudioStreamFactory(factory) { playerEngine.activeHttpHeaderFields }
        },
        streamingVadFactory = SileroStreamingVadFactory(
            runtime = playerEngine.onDeviceSpeechRuntime,
            modelManager = modelManager,
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
            onLog = ::androidSubtitleLog,
        ),
        onLog = ::androidSubtitleLog,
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
        val localModelId: OnDeviceAsrModelId,
        val useSileroVad: Boolean,
        val vadModelName: String,
        val asrBaseUrl: String,
        val asrApiKey: String,
        val asrModel: String,
        val translationEnabled: Boolean,
        val translationBackendKind: AiSubtitleBackendKind,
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
        onCuesUpdated = { cues, covered -> queuePublish(cues, covered) },
        isNativeTrackMountedProvider = { trackPublisher?.isMounted == true },
        streamFactory = streamFactory,
        streamingVadFactory = streamingVadFactory,
    )

    @Volatile
    private var showBilingual: Boolean = true

    private val publishLock = Any()
    private var publishJob: Job? = null
    private var pendingPublish: Pair<List<LiveSubtitleCue>, List<Pair<Long, Long>>>? = null

    private fun queuePublish(cues: List<LiveSubtitleCue>, covered: List<Pair<Long, Long>>) {
        if (trackPublisher == null) return
        synchronized(publishLock) {
            pendingPublish = cues to covered
            if (publishJob == null) {
                publishJob = scope.launch(workerDispatcher) {
                    delay(PUBLISH_INTERVAL_MS)
                    synchronized(publishLock) {
                        publishJob = null
                        publishPendingLocked()
                    }
                }
            }
        }
    }

    private fun flushPendingPublish() {
        synchronized(publishLock) {
            publishJob?.cancel()
            publishJob = null
            publishPendingLocked()
        }
    }

    private fun publishPendingLocked() {
        val (cues, covered) = pendingPublish ?: return
        pendingPublish = null
        trackPublisher?.publish(cues, covered, showBilingual)
    }

    @Volatile
    private var activeKey: SessionKey? = null

    @Volatile
    private var seekDebounceJob: Job? = null

    private val emptyModelStates = MutableStateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>>(emptyMap())
    private val emptyTranslationModelStates =
        MutableStateFlow<Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>>(emptyMap())
    private val emptySileroVadState = MutableStateFlow(false)

    val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>>
        get() = modelManager?.modelStates ?: emptyModelStates

    val translationModelStates: StateFlow<Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>>
        get() = modelManager?.translationModelStates ?: emptyTranslationModelStates

    val sileroVadInstalled: StateFlow<Boolean>
        get() = modelManager?.sileroVadInstalled ?: emptySileroVadState

    val state: StateFlow<AiSubtitleSessionState>
        get() = orchestrator.state

    fun syncPlayback(
        mediaUri: String?,
        audioTrackIndex: Int?,
        positionMs: Long,
        isActivePlayback: Boolean,
        settings: AiSubtitleSettings,
        mediaTitle: String? = null,
    ) {
        val clean = settings.sanitized()
        if (!clean.enabled || !isActivePlayback || mediaUri.isNullOrBlank()) {
            if (activeKey != null) {
                stop()
            }
            return
        }

        val vadModelName = if (clean.useSileroVad) {
            modelManager?.resolveSileroVadFile()?.name ?: "energy"
        } else {
            "energy"
        }
        val nextKey = SessionKey(
            mediaUri = mediaUri,
            audioTrackIndex = audioTrackIndex,
            backendKind = clean.backendKind,
            localModelId = clean.localModelId,
            useSileroVad = clean.useSileroVad,
            vadModelName = vadModelName,
            asrBaseUrl = clean.asrBaseUrl,
            asrApiKey = clean.asrApiKey,
            asrModel = clean.asrModel,
            translationEnabled = clean.translationEnabled,
            translationBackendKind = clean.translationBackendKind,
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
            showBilingual = clean.showBilingual
            val activeTranscriptionEngine = when (clean.backendKind) {
                AiSubtitleBackendKind.ON_DEVICE_LOCAL -> onDeviceTranscriptionEngine
                AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE -> cloudTranscriptionEngine
            }
            val modelLabel = if (clean.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                clean.localModelId.name
            } else {
                clean.asrModel
            }
            val cacheKey = buildSubtitleCacheKey(mediaUri, audioTrackIndex, clean, vadModelName)
            flushPendingPublish()
            val cachedSnapshot = trackPublisher?.prepareSession(
                sessionKey = cacheKey,
                bilingual = clean.showBilingual,
            )
            val activeTranslationEngine = when {
                clean.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL ->
                    onDeviceTranslationEngine?.takeIf { it.isAvailable() }
                        ?: translationEngine?.takeIf { it.isAvailable() }
                else ->
                    translationEngine?.takeIf { it.isAvailable() }
                        ?: onDeviceTranslationEngine?.takeIf { it.isAvailable() }
            }
            val translationConfigured = clean.translationEnabled && clean.targetLanguage.isNotBlank()
            val asrAvailable = activeTranscriptionEngine.isAvailable()
            onLog(
                "session start track=$audioTrackIndex vad_configured=$vadModelName " +
                    "backend=${clean.backendKind} model=$modelLabel asr=${activeTranscriptionEngine.id} " +
                    "asr_available=$asrAvailable translation_configured=$translationConfigured " +
                    "translation_preference=${clean.translationBackendKind} " +
                    "translation=${activeTranslationEngine?.id ?: "none"} " +
                    "target=${clean.targetLanguage.takeIf { translationConfigured } ?: "off"} " +
                    "pos=${positionMs}ms cachedCues=${cachedSnapshot?.cues?.size ?: 0}",
            )
            orchestrator.start(
                mediaUri = mediaUri,
                transcriptionEngine = activeTranscriptionEngine,
                translationEngine = activeTranslationEngine,
                config = clean.toRuntimeConfig(),
                audioTrackIndex = audioTrackIndex,
                initialPositionMs = positionMs,
                mediaTitle = mediaTitle,
            )
            if (cachedSnapshot != null) {
                orchestrator.hydrate(cachedSnapshot.cues, cachedSnapshot.coveredIntervals)
            }
        } else {
            if (showBilingual != clean.showBilingual) {
                showBilingual = clean.showBilingual
                trackPublisher?.publish(
                    cues = orchestrator.snapshotCues(),
                    coveredIntervals = orchestrator.snapshotCoveredIntervals(),
                    bilingual = showBilingual,
                    forceReload = true,
                )
            }
            orchestrator.onPlaybackPositionChanged(positionMs)
        }
    }

    private fun buildSubtitleCacheKey(
        mediaUri: String,
        audioTrackIndex: Int?,
        clean: AiSubtitleSettings,
        vadModelName: String,
    ): String {
        return listOf(
            mediaUri,
            audioTrackIndex?.toString().orEmpty(),
            // Earlier streaming caches may have marked buffered speech as covered.
            if (clean.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                clean.backendKind.name + "-media-clock-v3"
            } else {
                clean.backendKind.name
            },
            if (clean.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                clean.localModelId.name
            } else {
                clean.asrModel
            },
            clean.useSileroVad.toString(),
            "vad-model-v2",
            vadModelName,
            clean.sourceLanguage,
            clean.targetLanguage.takeIf { clean.translationEnabled }.orEmpty(),
            clean.translationBackendKind.name.takeIf { clean.translationEnabled }.orEmpty(),
            clean.translationModel.takeIf {
                clean.translationEnabled && clean.translationBackendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            }.orEmpty(),
            clean.effectiveTranslationBaseUrl.takeIf {
                clean.translationEnabled && clean.translationBackendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            }.orEmpty(),
            "translation-cache-v2".takeIf { clean.translationEnabled }.orEmpty(),
            // Keep source and translation together in the internal cache.
            dev.gyro.core.model.OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT.name.plus("-translation-cache-v2").takeIf {
                clean.translationEnabled && clean.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL
            }.orEmpty(),
        ).joinToString("|")
    }

    fun onSeek(positionMs: Long) {
        if (activeKey == null) return
        seekDebounceJob?.cancel()
        seekDebounceJob = scope.launch(workerDispatcher) {
            delay(SEEK_DEBOUNCE_MS)
            if (activeKey != null) {
                orchestrator.onSeek(positionMs)
            }
        }
    }

    fun exportSrt(bilingual: Boolean = true): String =
        orchestrator.exportSrt(bilingual = bilingual)

    suspend fun testConnection(baseUrl: String, apiKey: String): Result<Int> =
        transcriptionClient?.testConnection(baseUrl, apiKey)
            ?: Result.failure(IllegalStateException("OpenAI transcription client is unavailable"))

    suspend fun downloadModel(id: OnDeviceAsrModelId): Result<Unit> =
        modelManager?.downloadModel(id)?.map { }
            ?: Result.failure(IllegalStateException("On-device model manager is unavailable"))

    fun cancelModelDownload(id: OnDeviceAsrModelId) {
        modelManager?.cancelDownload(id)
    }

    suspend fun importLocalModelArchive(
        id: OnDeviceAsrModelId,
        archiveStream: java.io.InputStream,
    ): Result<Unit> =
        modelManager?.importLocalArchive(id, archiveStream)?.map { }
            ?: Result.failure(IllegalStateException("On-device model manager is unavailable"))

    suspend fun downloadSileroVad(): Result<Unit> =
        modelManager?.downloadSileroVad()?.map { }
            ?: Result.failure(IllegalStateException("On-device model manager is unavailable"))

    suspend fun deleteModel(id: OnDeviceAsrModelId): Long =
        modelManager?.deleteModel(id) ?: 0L

    suspend fun downloadTranslationModel(id: OnDeviceTranslationModelId): Result<Unit> =
        modelManager?.downloadTranslationModel(id)?.map { }
            ?: Result.failure(IllegalStateException("On-device model manager is unavailable"))

    fun cancelTranslationModelDownload(id: OnDeviceTranslationModelId) {
        modelManager?.cancelTranslationDownload(id)
    }

    suspend fun importLocalTranslationModel(
        id: OnDeviceTranslationModelId,
        fileStream: java.io.InputStream,
    ): Result<Unit> =
        modelManager?.importLocalTranslationModel(id, fileStream)?.map { }
            ?: Result.failure(IllegalStateException("On-device model manager is unavailable"))

    suspend fun deleteTranslationModel(id: OnDeviceTranslationModelId): Long =
        modelManager?.deleteTranslationModel(id) ?: 0L

    fun pause() {
        seekDebounceJob?.cancel()
        seekDebounceJob = null
        activeKey = null
        orchestrator.pauseWorker()
        flushPendingPublish()
    }

    fun stop() {
        seekDebounceJob?.cancel()
        seekDebounceJob = null
        activeKey = null
        orchestrator.stop()
        flushPendingPublish()
        trackPublisher?.detach()
        if (onDeviceSpeechRuntime != null) {
            scope.launch(workerDispatcher) {
                runCatching { onDeviceSpeechRuntime.release() }
            }
        }
    }

    private companion object {
        const val SEEK_DEBOUNCE_MS = 250L
        const val PUBLISH_INTERVAL_MS = 500L
    }
}

private fun androidSubtitleLog(message: String) {
    runCatching { android.util.Log.i("Gyro/AiSubtitle", message) }
}
