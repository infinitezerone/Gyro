package dev.gyro.core.aisubtitle

import android.content.Context
import android.content.pm.ApplicationInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleCloudRepository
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
import dev.gyro.core.model.formatTargetLanguageLabel
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.OnDeviceTranslationRuntime
import dev.gyro.engine.api.PlayerEngine
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Application-scoped AI live subtitle session controller wiring [LiveSubtitleOrchestrator], the low-level audio extractor,
 * cloud/on-device recognition and translation engines, and persisted settings.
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
    private val cloudRepository: AiSubtitleCloudRepository? = null,
    private val modelManager: AiSubtitleModelManager? = null,
    private val onDeviceSpeechRuntime: OnDeviceSpeechRuntime? = null,
    private val onDeviceTranslationRuntime: OnDeviceTranslationRuntime? = null,
    private val streamFactory: LookaheadAudioStreamFactory? = null,
    private val streamingVadFactory: StreamingVadFactory? = null,
    private val onLog: (String) -> Unit = {},
    private val startDebounceMs: Long = 0L,
    debugEvalDir: File? = null,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        playerEngine: PlayerEngine,
        cloudRepository: AiSubtitleCloudRepository,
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
        vad = SileroVadDetector(
            runtime = playerEngine.onDeviceSpeechRuntime,
            modelManager = modelManager,
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
            onLog = ::androidSubtitleLog,
        ),
        cloudTranscriptionEngine = OpenAiCompatibleTranscriptionEngine(cloudRepository) {
            settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings()
        },
        onDeviceTranscriptionEngine = OnDeviceSherpaTranscriptionEngine(
            runtime = playerEngine.onDeviceSpeechRuntime,
            modelManager = modelManager,
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
        ),
        translationEngine = OpenAiCompatibleTranslationEngine(cloudRepository) {
            settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings()
        },
        onDeviceTranslationEngine = OnDeviceHyMt3TranslationEngine(
            runtime = playerEngine.onDeviceTranslationRuntime,
            modelManager = modelManager,
            settingsProvider = { settingsRepository.currentSettings?.aiSubtitle ?: AiSubtitleSettings() },
            onLog = { msg -> android.util.Log.i("Gyro/AiSubtitle", msg) },
        ),
        scope = appScope,
        workerDispatcher = workerDispatcher,
        cloudRepository = cloudRepository,
        modelManager = modelManager,
        onDeviceSpeechRuntime = playerEngine.onDeviceSpeechRuntime,
        onDeviceTranslationRuntime = playerEngine.onDeviceTranslationRuntime,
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
        startDebounceMs = DEFAULT_START_DEBOUNCE_MS,
        debugEvalDir = if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            File(context.cacheDir, DEBUG_EVAL_DIR_NAME)
        } else {
            null
        },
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

    private val evalRecorder = AiSubtitleEvalRecorder(debugEvalDir)

    private val orchestrator = LiveSubtitleOrchestrator(
        audioFeeder = audioFeeder,
        vad = vad,
        scope = scope,
        workerDispatcher = workerDispatcher,
        onLog = onLog,
        streamFactory = streamFactory,
        streamingVadFactory = streamingVadFactory,
        onTranslationEvaluated = if (debugEvalDir != null) evalRecorder::recordTranslated else null,
    )

    private val sessionLock = Any()

    @Volatile
    private var activeKey: SessionKey? = null

    @Volatile
    private var activeOwner: Any? = null

    @Volatile
    private var seekDebounceJob: Job? = null

    @Volatile
    private var startDebounceJob: Job? = null

    @Volatile
    private var pendingKey: SessionKey? = null

    @Volatile
    private var pendingPositionMs: Long = 0L

    @Volatile
    private var textTranslationJob: Job? = null

    private val _textTranslationState =
        MutableStateFlow<TextSubtitleTranslationState>(TextSubtitleTranslationState.Idle)
    val textTranslationState: StateFlow<TextSubtitleTranslationState> =
        _textTranslationState.asStateFlow()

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

    /**
     * Checks whether the currently selected ASR engine (and translation engine, when translation
     * is enabled with a target language) is ready to run.
     */
    fun isConfigured(settings: AiSubtitleSettings): Boolean {
        if (modelManager != null && !modelManager.sileroVadInstalled.value) return false
        val clean = settings.sanitized()
        val activeAsr = when (clean.backendKind) {
            AiSubtitleBackendKind.ON_DEVICE_LOCAL -> onDeviceTranscriptionEngine
            AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE -> cloudTranscriptionEngine
        }
        if (!activeAsr.isAvailable()) return false
        if (clean.effectiveTranslationTarget() == null) return true
        val activeTranslation = when (clean.translationBackendKind) {
            AiSubtitleBackendKind.ON_DEVICE_LOCAL -> onDeviceTranslationEngine
            AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE -> translationEngine
        }
        return activeTranslation?.isAvailable() == true
    }

    /**
     * Checks whether text subtitle translation is ready to run (decoupled from Silero VAD and ASR).
     */
    fun isTranslationConfigured(settings: AiSubtitleSettings): Boolean {
        val clean = settings.sanitized()
        if (clean.targetLanguage.isBlank()) return false
        return resolveTextTranslationEngine(clean) != null
    }

    /**
     * Resolves a translation engine for explicit text subtitle translation, preferring the user's
     * configured backend and falling back to the other backend when available.
     */
    fun resolveTextTranslationEngine(settings: AiSubtitleSettings): SubtitleTranslationEngine? {
        val clean = settings.sanitized()
        if (clean.targetLanguage.isBlank()) return null
        return when (clean.translationBackendKind) {
            AiSubtitleBackendKind.ON_DEVICE_LOCAL ->
                onDeviceTranslationEngine?.takeIf { it.isAvailable() }
                    ?: translationEngine?.takeIf { it.isAvailable() }
            AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE ->
                translationEngine?.takeIf { it.isAvailable() }
                    ?: onDeviceTranslationEngine?.takeIf { it.isAvailable() }
        }
    }

    fun syncPlayback(
        mediaUri: String?,
        audioTrackIndex: Int?,
        positionMs: Long,
        isActivePlayback: Boolean,
        settings: AiSubtitleSettings,
        owner: Any? = null,
    ) {
        synchronized(sessionLock) {
            val clean = settings.sanitized()
            if (!clean.enabled || !isActivePlayback || mediaUri.isNullOrBlank()) {
                if (owner != null && activeOwner != null && activeOwner !== owner) {
                    return
                }
                cancelPendingStart()
                if (activeKey != null) {
                    stop(owner)
                }
                return
            }

            val vadModelName = if (modelManager == null) {
                VAD_MODEL_UNMANAGED
            } else {
                modelManager.resolveSileroVadFile()?.name ?: VAD_MODEL_MISSING
            }
            val nextKey = SessionKey(
                mediaUri = mediaUri,
                audioTrackIndex = audioTrackIndex,
                backendKind = clean.backendKind,
                localModelId = clean.localModelId,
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
                if (startDebounceMs <= 0L) {
                    cancelPendingStart()
                    startSession(nextKey, clean, vadModelName, positionMs, owner)
                } else {
                    if (pendingKey == nextKey && startDebounceJob?.isActive == true) {
                        activeOwner = owner
                        pendingPositionMs = positionMs
                        return
                    }
                    startDebounceJob?.cancel()
                    if (activeKey != null && activeKey?.mediaUri != nextKey.mediaUri) {
                        orchestrator.pauseWorker()
                    }
                    activeOwner = owner
                    pendingKey = nextKey
                    pendingPositionMs = positionMs
                    startDebounceJob = scope.launch(workerDispatcher) {
                        delay(startDebounceMs)
                        synchronized(sessionLock) {
                            if (pendingKey == nextKey) {
                                val targetPos = pendingPositionMs
                                val targetOwner = activeOwner
                                pendingKey = null
                                startDebounceJob = null
                                startSession(nextKey, clean, vadModelName, targetPos, targetOwner)
                            }
                        }
                    }
                }
            } else {
                activeOwner = owner
                cancelPendingStart()
                orchestrator.onPlaybackPositionChanged(positionMs)
            }
        }
    }

    private fun cancelPendingStart() = synchronized(sessionLock) {
        startDebounceJob?.cancel()
        startDebounceJob = null
        pendingKey = null
    }

    private fun startSession(
        nextKey: SessionKey,
        clean: AiSubtitleSettings,
        vadModelName: String,
        positionMs: Long,
        owner: Any?,
    ) {
        if (vadModelName == VAD_MODEL_MISSING) {
            activeKey = nextKey
            activeOwner = owner
            onLog(
                "session skipped (vad_unavailable) track=${nextKey.audioTrackIndex} " +
                    "backend=${clean.backendKind} model=${clean.localModelId}",
            )
            orchestrator.reportError(SILERO_VAD_MODEL_MISSING_MESSAGE)
            return
        }
        activeKey = nextKey
        activeOwner = owner
        evalRecorder.resetSession()
        val activeTranscriptionEngine = when (clean.backendKind) {
            AiSubtitleBackendKind.ON_DEVICE_LOCAL -> onDeviceTranscriptionEngine
            AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE -> cloudTranscriptionEngine
        }
        val modelLabel = if (clean.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
            clean.localModelId.name
        } else {
            clean.asrModel
        }
        val translationConfigured = clean.effectiveTranslationTarget() != null
        val activeTranslationEngine = if (translationConfigured) {
            when {
                clean.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL ->
                    onDeviceTranslationEngine?.takeIf { it.isAvailable() }
                        ?: translationEngine?.takeIf { it.isAvailable() }
                else ->
                    translationEngine?.takeIf { it.isAvailable() }
                        ?: onDeviceTranslationEngine?.takeIf { it.isAvailable() }
            }
        } else {
            null
        }
        val asrAvailable = activeTranscriptionEngine.isAvailable()
        if (!asrAvailable) {
            onLog(
                "session skipped (asr_unavailable) track=${nextKey.audioTrackIndex} " +
                    "backend=${clean.backendKind} model=$modelLabel asr=${activeTranscriptionEngine.id}",
            )
            stop(owner)
            return
        }
        val profile = SubtitlePipelineProfileResolver.resolve(
            mediaUri = nextKey.mediaUri,
            settings = clean,
            asrBackend = activeTranscriptionEngine.backendKind,
            translationBackend = activeTranslationEngine?.backendKind,
        )
        onLog(
            "session start track=${nextKey.audioTrackIndex} vad_configured=$vadModelName " +
                "backend=${clean.backendKind} model=$modelLabel asr=${activeTranscriptionEngine.id} " +
                "asr_available=$asrAvailable asr_family=${profile.asrFamily} remote=${profile.isRemoteMedia} " +
                "translation_configured=$translationConfigured " +
                "translation_preference=${clean.translationBackendKind} " +
                "translation=${activeTranslationEngine?.id ?: "none"} " +
                "tr_batch=${profile.translationBatchSize} " +
                "target=${clean.targetLanguage.takeIf { translationConfigured } ?: "off"} " +
                "pos=${positionMs}ms",
        )
        orchestrator.start(
            mediaUri = nextKey.mediaUri,
            transcriptionEngine = activeTranscriptionEngine,
            translationEngine = activeTranslationEngine,
            config = clean.toRuntimeConfig(),
            audioTrackIndex = nextKey.audioTrackIndex,
            initialPositionMs = positionMs,
            profile = profile,
        )
    }

    fun setScrubbing(active: Boolean) {
        if (activeKey == null) return
        if (active) {
            seekDebounceJob?.cancel()
            orchestrator.pauseWorker()
        } else if (seekDebounceJob?.isActive != true) {
            orchestrator.resumeIfPaused()
        }
    }

    fun onSeek(positionMs: Long) {
        if (activeKey == null) return
        seekDebounceJob?.cancel()
        orchestrator.pauseWorker()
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
        cloudRepository?.testTranscriptionConnection(baseUrl, apiKey)
            ?: Result.failure(IllegalStateException("OpenAI transcription client is unavailable"))

    suspend fun testTranslationConnection(baseUrl: String, apiKey: String, model: String): Result<Int> =
        cloudRepository?.testTranslationConnection(baseUrl, apiKey, model)
            ?: Result.failure(IllegalStateException("OpenAI translation client is unavailable"))

    suspend fun downloadModel(id: OnDeviceAsrModelId): Result<Unit> =
        modelManager?.downloadModel(id)?.map { }
            ?: Result.failure(IllegalStateException("On-device model manager is unavailable"))

    fun enqueueModelDownload(id: OnDeviceAsrModelId) {
        modelManager?.enqueueModelDownload(id)
    }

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

    fun enqueueTranslationModelDownload(id: OnDeviceTranslationModelId) {
        modelManager?.enqueueTranslationModelDownload(id)
    }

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

    fun cancelTextSubtitleTranslation() {
        textTranslationJob?.cancel()
        textTranslationJob = null
        _textTranslationState.value = TextSubtitleTranslationState.Idle
    }

    fun startTextSubtitleTranslation(
        sourceFile: File?,
        extractEmbedded: (suspend (File) -> Int)?,
        sourceFormatHint: String?,
        trackTitle: String,
        settings: AiSubtitleSettings,
        mediaTitle: String? = null,
        preferAssExtraction: Boolean = false,
        onCompleted: suspend (File, String) -> Unit,
    ) {
        val clean = settings.sanitized()
        val translator = resolveTextTranslationEngine(clean)
        if (translator == null || clean.targetLanguage.isBlank()) {
            _textTranslationState.value = TextSubtitleTranslationState.Failed(
                "Translation engine or target language is not configured",
            )
            return
        }
        val cacheDir = modelManager?.subtitleTrackCacheDir()
            ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp", "subtitle_tracks")

        textTranslationJob?.cancel()
        textTranslationJob = scope.launch(workerDispatcher) {
            var tempExtracted: File? = null
            try {
                val inputFile = if (sourceFile != null && sourceFile.isFile) {
                    sourceFile
                } else {
                    _textTranslationState.value = TextSubtitleTranslationState.Extracting(trackTitle)
                    cacheDir.mkdirs()
                    val extractExt = if (preferAssExtraction) ".ass" else ".srt"
                    val out = File.createTempFile("extract_sub_", extractExt, cacheDir)
                    tempExtracted = out
                    val count = extractEmbedded?.invoke(out) ?: 0
                    if (count <= 0 || !out.isFile || out.length() <= 0L) {
                        throw IllegalStateException("Failed to extract text subtitle track")
                    }
                    out
                }

                val rawText = inputFile.readText(Charsets.UTF_8)
                val doc = TextSubtitleDocument.parse(
                    raw = rawText,
                    formatHint = sourceFormatHint ?: inputFile.name,
                )
                if (doc.items.isEmpty()) {
                    throw IllegalStateException("No translatable lines found in subtitle track")
                }

                val total = doc.items.size
                val targetLabel = formatTargetLanguageLabel(clean.targetLanguage)
                _textTranslationState.value = TextSubtitleTranslationState.Translating(
                    completedCues = 0,
                    totalCues = total,
                    trackTitle = trackTitle,
                    targetLanguage = targetLabel,
                )
                val modelTag = if (translator.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) {
                    clean.translationModel
                } else {
                    "on_device"
                }
                val outputFile = TextSubtitleTranslator.translateDocument(
                    document = doc,
                    translator = translator,
                    targetLanguage = clean.targetLanguage,
                    bilingual = clean.showBilingual,
                    modelTag = modelTag,
                    cacheDir = cacheDir,
                    mediaTitle = mediaTitle,
                    onProgress = { completed, count ->
                        _textTranslationState.value = TextSubtitleTranslationState.Translating(
                            completedCues = completed,
                            totalCues = count,
                            trackTitle = trackTitle,
                            targetLanguage = targetLabel,
                        )
                    },
                )
                val displayTitle = "$trackTitle ($targetLabel)"
                onCompleted(outputFile, displayTitle)
                _textTranslationState.value = TextSubtitleTranslationState.Idle
            } catch (ce: CancellationException) {
                _textTranslationState.value = TextSubtitleTranslationState.Idle
                throw ce
            } catch (t: Throwable) {
                onLog("text subtitle translation failed: ${t.message}")
                _textTranslationState.value = TextSubtitleTranslationState.Failed(
                    t.message ?: t.javaClass.simpleName,
                )
            } finally {
                tempExtracted?.let { runCatching { it.delete() } }
            }
        }
    }

    fun pause() {
        cancelPendingStart()
        seekDebounceJob?.cancel()
        seekDebounceJob = null
        activeKey = null
        activeOwner = null
        orchestrator.pauseWorker()
    }

    fun stop(owner: Any? = null) {
        synchronized(sessionLock) {
            if (owner != null && activeOwner != null && activeOwner !== owner) {
                return
            }
            cancelPendingStart()
            seekDebounceJob?.cancel()
            seekDebounceJob = null
            activeKey = null
            activeOwner = null
            orchestrator.stop()
            if (onDeviceSpeechRuntime != null || onDeviceTranslationRuntime != null) {
                scope.launch(workerDispatcher) {
                    runCatching { onDeviceSpeechRuntime?.release() }
                    runCatching { onDeviceTranslationRuntime?.release() }
                }
            }
        }
    }

    private companion object {
        const val SEEK_DEBOUNCE_MS = 250L
        const val DEFAULT_START_DEBOUNCE_MS = 120L
        const val VAD_MODEL_MISSING = "missing"
        const val VAD_MODEL_UNMANAGED = "unmanaged"
        const val DEBUG_EVAL_DIR_NAME = "ai_sub_eval"
    }
}

private fun androidSubtitleLog(message: String) {
    runCatching { android.util.Log.i("Gyro/AiSubtitle", message) }
}
