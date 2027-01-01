package dev.gyro.engine

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.Uri
import android.view.Display
import android.view.Surface
import androidx.core.graphics.createBitmap
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.EmbeddedSubtitleTrack
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SUBTITLE_FONTS_DIR_NAME
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.audio.AndroidAudioOutputProbe
import dev.gyro.engine.audio.AudioEffectsController
import dev.gyro.engine.audio.AudioFocusController
import dev.gyro.engine.audio.AudioOutputProbe
import dev.gyro.engine.audio.GyroAudioFocusManager
import dev.gyro.engine.config.HwdecValues
import dev.gyro.engine.config.DecoderResolver
import dev.gyro.engine.config.MpvOption
import dev.gyro.engine.config.MpvOptionConfigurator
import dev.gyro.engine.media.DefaultMediaResourceResolver
import dev.gyro.engine.media.MediaInfoExtractor
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.media.MediaResourceResolver
import dev.gyro.engine.model.HdrDisplayCapabilities
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendFailure
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.session.MediaLoadCoordinator
import dev.gyro.engine.session.PlaybackLifecycleController
import dev.gyro.engine.session.PlaybackTimelineController
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.tracks.TrackAndChapterManager
import dev.gyro.engine.tuning.SyncTuningController
import dev.gyro.engine.video.ShaderController
import dev.gyro.engine.video.ShaderManager
import dev.gyro.engine.video.VideoEffectsController
import dev.gyro.engine.video.VideoGeometryCoordinator
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.gyro.engine.config.TlsCaBundle
import java.io.File

typealias MpvLoadException = dev.gyro.engine.session.MpvLoadException

/**
 * Unified playback engine facade.
 * Coordinates domain subsystems, manages native lifecycle, and exposes reactive playback state.
 */
class GyroPlayerEngine(
    private val context: Context? = null,
    private val bridge: MpvNativeBridge = RealMpvNativeBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val resolver: MediaResourceResolver = if (context != null) DefaultMediaResourceResolver(context, ioDispatcher) else MediaResourceResolver.Direct,
    /** Shared by the option configurator and the load path; see [DecoderResolver]. */
    private val decoderResolver: DecoderResolver = DecoderResolver(),
    private val configurator: MpvOptionConfigurator = MpvOptionConfigurator(
        tlsCaFile = context?.let { TlsCaBundle.ensureInstalled(it) },
        shaderCacheDir = context?.let {
            runCatching {
                File(it.cacheDir, "mpv_shaders").apply { mkdirs() }.absolutePath
            }.getOrNull()
        },
        subFontsDir = context?.let {
            runCatching {
                File(it.filesDir, SUBTITLE_FONTS_DIR_NAME).apply { mkdirs() }.absolutePath
            }.getOrNull()
        },
        decoderResolver = decoderResolver,
    ),
    internal val store: PlaybackStore = PlaybackStore(),
    private val onDeviceSpeechRuntimeFactory: ((CoroutineDispatcher) -> dev.gyro.engine.api.OnDeviceSpeechRuntime?)? = null,
    private val onDeviceTranslationRuntimeFactory: (() -> dev.gyro.engine.api.OnDeviceTranslationRuntime?)? = null,
    /**
     * Serial lane for work that reads mpv but is not a write: event handlers and HDR resolution.
     * Kept separate from the write queue so a blocked read cannot stall playback commands.
     */
    private val eventWorkQueue: SerialTaskQueue = SerialTaskQueue("MpvEvents"),
    /**
     * Separate lane for heavy track/chapter/edition metadata scans so `FIRST_FRAME` and geometry
     * updates on [eventWorkQueue] are never queued behind dozens of `track-list` JNI reads.
     */
    private val metadataWorkQueue: SerialTaskQueue = SerialTaskQueue("MpvMetadata"),
    override val shaders: ShaderController = ShaderController(bridge, ShaderManager(context), store, ioDispatcher),
    override val geometry: VideoGeometryCoordinator = VideoGeometryCoordinator(bridge, store, eventWorkQueue),
    override val audio: AudioEffectsController = AudioEffectsController(
        bridge = bridge,
        store = store,
        outputProbe = context?.let(::AndroidAudioOutputProbe) ?: AudioOutputProbe.None,
    ),
    override val video: VideoEffectsController = VideoEffectsController(bridge, store),
    override val trackManager: TrackAndChapterManager = TrackAndChapterManager(
        bridge = bridge,
        store = store,
        metadataQueue = metadataWorkQueue,
        shouldOffloadMetadata = { eventWorkQueue.isWorkerThread },
    ),
    override val tuning: SyncTuningController = SyncTuningController(bridge, store),
    val abLoop: dev.gyro.engine.session.AbLoopController = dev.gyro.engine.session.AbLoopController(bridge, store),
    internal val timeline: PlaybackTimelineController =
        PlaybackTimelineController(bridge, geometry, trackManager, store = store),
    audioFocus: AudioFocusController? = null,
    private val remoteResolver: dev.gyro.core.model.RemoteMediaResolver? = null,
    private val displayRefreshRateProvider: () -> Float? = { defaultDisplayRefreshRate(context) },
    private val isMeteredNetworkProvider: (() -> Boolean)? = null,
) : dev.gyro.engine.api.PlayerEngine {

    companion object {
        private fun defaultDisplayRefreshRate(context: Context?): Float? = runCatching {
            val ctx = context ?: return null
            val manager = ctx.getSystemService(DisplayManager::class.java) ?: return null
            val display = manager.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val rate = display.mode?.refreshRate ?: return null
            rate.takeIf { it in 20f..300f }
        }.getOrNull()
    }

    private val _engineCoreInfo = MutableStateFlow(EngineCoreInfo())
    override val engineCoreInfo: StateFlow<EngineCoreInfo> = _engineCoreInfo.asStateFlow()

    override val audioPcmExtractor: dev.gyro.engine.api.AudioPcmExtractor? = null

    override val audioPcmStreamFactory: dev.gyro.engine.api.AudioPcmStreamFactory? by lazy {
        context?.let { MpvAudioTapPcmStreamFactory() }
    }

    override val onDeviceSpeechRuntime: dev.gyro.engine.api.OnDeviceSpeechRuntime? by lazy {
        context?.let {
            onDeviceSpeechRuntimeFactory?.invoke(ioDispatcher)
                ?: java.util.ServiceLoader.load(
                    dev.gyro.engine.api.OnDeviceSpeechRuntime::class.java,
                    javaClass.classLoader,
                ).firstOrNull()
        }
    }

    override val onDeviceTranslationRuntime: dev.gyro.engine.api.OnDeviceTranslationRuntime? by lazy {
        onDeviceTranslationRuntimeFactory?.invoke()
            ?: java.util.ServiceLoader.load(
                dev.gyro.engine.api.OnDeviceTranslationRuntime::class.java,
                javaClass.classLoader,
            ).firstOrNull()
    }

    override val activeHttpHeaderFields: String?
        get() = loadCoordinator.activeHttpHeaderFields

    override fun extractVideoFrame(path: String, maxWidth: Int, maxHeight: Int): ByteArray? =
        try {
            GyroNative.preload()
            GyroNative.extractVideoFrameRgba(path, maxWidth, maxHeight)
        } catch (_: Exception) {
            null
        }

    override fun extractVideoFrameAt(
        path: String,
        timeMs: Long,
        maxWidth: Int,
        maxHeight: Int,
    ): ByteArray? =
        try {
            GyroNative.preload()
            GyroNative.extractVideoFrameAtRgba(path, timeMs, maxWidth, maxHeight)
        } catch (_: Exception) {
            null
        }

    override fun releaseVideoFrameExtractor() {
        try {
            GyroNative.preload()
            GyroNative.releaseVideoFrameExtractor()
        } catch (_: Exception) {
            // Native library unavailable in host tests or uninitialized environments.
        }
    }

    override fun extractSubtitleTrackToSrt(uri: Uri, subtitleOrdinal: Int, outSrtPath: String): Int =
        try {
            GyroNative.preload()
            when (uri.scheme?.lowercase()) {
                "content" -> {
                    val ctx = context ?: return 0
                    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        GyroNative.extractSubtitleTrackToSrt(
                            inputPath = "/proc/self/fd/${pfd.fd}",
                            subtitleOrdinal = subtitleOrdinal,
                            outSrtPath = outSrtPath,
                        ).also {
                            runCatching { android.util.Log.i("Gyro/Engine", "subtitle extract result=$it path=/proc/self/fd/${pfd.fd}") }
                        }
                    } ?: run {
                        runCatching { android.util.Log.w("Gyro/Engine", "subtitle extract: cannot open fd for $uri") }
                        0
                    }
                }
                "file" -> GyroNative.extractSubtitleTrackToSrt(
                    inputPath = uri.path ?: uri.toString(),
                    subtitleOrdinal = subtitleOrdinal,
                    outSrtPath = outSrtPath,
                )
                null -> GyroNative.extractSubtitleTrackToSrt(
                    inputPath = uri.toString(),
                    subtitleOrdinal = subtitleOrdinal,
                    outSrtPath = outSrtPath,
                )
                else -> 0
            }
        } catch (t: Throwable) {
            runCatching {
                android.util.Log.w("Gyro/Engine", "subtitle track extraction failed for $uri", t)
            }
            0
        }

    override fun listTextSubtitleTracks(uri: Uri): List<EmbeddedSubtitleTrack> =
        try {
            GyroNative.preload()
            val raw = when (uri.scheme?.lowercase()) {
                "content" -> {
                    val ctx = context ?: return emptyList()
                    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        GyroNative.listTextSubtitleTracks("/proc/self/fd/${pfd.fd}")
                    }
                }
                "file" -> GyroNative.listTextSubtitleTracks(uri.path ?: uri.toString())
                null -> GyroNative.listTextSubtitleTracks(uri.toString())
                else -> null
            }
            if (raw.isNullOrBlank()) emptyList() else parseTextSubtitleTrackList(raw)
        } catch (t: Throwable) {
            runCatching {
                android.util.Log.w("Gyro/Engine", "subtitle track listing failed for $uri", t)
            }
            emptyList()
        }

    private val _renderBackendState = MutableStateFlow(RenderBackendState())
    override val renderBackendState: StateFlow<RenderBackendState> = _renderBackendState.asStateFlow()

    private val _facts = MutableSharedFlow<PlaybackFact>(extraBufferCapacity = 8)
    override val facts: Flow<PlaybackFact> = _facts.asSharedFlow()

    private val isInitialized = AtomicBoolean(false)
    private var engineJob = SupervisorJob()
    private var engineScope = CoroutineScope(engineJob + defaultDispatcher)

    init {
        shaders.bindScopeProvider { engineScope }
    }


    internal val playback: PlaybackLifecycleController = PlaybackLifecycleController(
        bridge = bridge,
        store = store,
        audioFocusManager = audioFocus ?: if (context != null) {
            GyroAudioFocusManager(
                context = context,
                listener = object : GyroAudioFocusManager.Listener {
                    override fun onPlayRequested() {
                        bridge.setPropertyBoolean("pause", false)
                    }

                    override fun onPauseRequested() {
                        bridge.setPropertyBoolean("pause", true)
                    }

                    override val isPlaying: Boolean
                        get() = store.current.isPlaying
                }
            )
        } else {
            AudioFocusController.NoOp
        },
        getTimePosMs = { timeline.timePosMs.value },
        getRequestedTitle = { loadCoordinator.requestedTitle },
        onReplay = { timeline.seekTo(0L) },
        onFact = { fact -> _facts.tryEmit(fact) },
        scopeProvider = { engineScope },
    )

    internal val loadCoordinator: MediaLoadCoordinator = MediaLoadCoordinator(
        bridge = bridge,
        store = store,
        resolver = resolver,
        timeline = timeline,
        geometry = geometry,
        audio = audio,
        tuning = tuning,
        playbackController = playback,
        coroutineScope = { engineScope },
        ensureInitialized = { ensureNativeInitialized() },
        configurator = configurator,
        remoteResolver = remoteResolver,
        context = context,
        decoderResolver = decoderResolver,
        emitFact = { fact -> _facts.tryEmit(fact) },
        isMeteredNetworkProvider = isMeteredNetworkProvider,
    )

    /**
     * Managed domain subsystems: observers, event dispatch, and state reset are orchestrated uniformly.
     */
    private val subsystems: List<EngineSubsystem> by lazy {
        listOf(geometry, trackManager, timeline, audio, video, tuning, shaders, abLoop, playback)
    }

    // =========================================================================
    // Reactive State Projections (Single source of truth: store.state)
    // =========================================================================

    override val state: StateFlow<PlaybackSnapshot> get() = store.state
    override val diagnostics: StateFlow<dev.gyro.engine.model.PlaybackDiagnostics> get() = store.diagnostics
    override val playbackState: StateFlow<PlaybackState> = store.select { it.playbackState }
    override val isPlaying: StateFlow<Boolean> = store.select { it.isPlaying }
    override val currentUri: StateFlow<Uri?> = store.select { it.currentUri }
    val mediaTitle: StateFlow<String> = store.select { it.mediaTitle }
    val speed: StateFlow<Float> = store.select { it.speed }
    override val timePosMs: StateFlow<Long> get() = timeline.timePosMs
    val durationMs: StateFlow<Long> get() = timeline.durationMs
    override val bufferedPosMs: StateFlow<Long> get() = timeline.bufferedPosMs
    override fun readCurrentPositionMs(): Long = timeline.readCurrentPositionMs()
    val isFileLoaded: Boolean get() = timeline.isFileLoaded
    override val render: RenderController = object : RenderController {
        override val isSurfaceAttached: Boolean
            get() = loadCoordinator.isSurfaceAttached

        override val isFirstFrameRendered: Boolean
            get() = geometry.firstFrameRendered.value

        override fun attachSurface(surface: Surface) =
            this@GyroPlayerEngine.attachSurface(surface)

        override fun detachSurface() =
            this@GyroPlayerEngine.detachSurface()

        override fun detachSurface(surface: Surface?) =
            this@GyroPlayerEngine.detachSurface(surface)

        override fun redraw() =
            this@GyroPlayerEngine.redraw()

        override fun requestSurfaceRebuild() =
            this@GyroPlayerEngine.requestSurfaceRebuild()

        override fun setContentTransform(matrix: FloatArray, isIdentity: Boolean) =
            GyroNative.setContentTransform(matrix, isIdentity)

        override fun setAmbientMode(enabled: Boolean) =
            GyroNative.setAmbientMode(enabled)

        override fun updateDisplayRefreshRate(rate: Float) =
            geometry.updateDisplayRefreshRate(rate)

        override fun updateSurfaceSize(width: Int, height: Int) =
            tuning.updateSurfaceSize(width, height)

        override fun setDisplayCapabilities(capabilities: HdrDisplayCapabilities) =
            geometry.setDisplayCapabilities(capabilities)
    }
    val isSurfaceAttached: Boolean get() = loadCoordinator.isSurfaceAttached

    fun addSubtitle(path: String) = trackManager.addSubtitle(path)
    fun addAudioTrack(path: String) = trackManager.addAudioTrack(path)

    // =========================================================================
    // Core Engine Lifecycle & Native Initialization
    // =========================================================================

    /**
     * Declares configuration (options and settings).
     * If native engine is not started yet, updates configuration memory and applies them when
     * playback or surface starts. If native engine is already started, applies runtime updates.
     */
    override fun configure(
        userOptions: Map<String, String>,
        settings: UserSettings,
    ) {
        val previousState = configurator.currentState
        val hdrOutput = settings.hdrOutput
        val toneMapping = settings.toneMapping
        val highQuality = settings.highQualityRendering
        if (previousState.isDefaultsOnly || previousState.settings.verboseLogging != settings.verboseLogging) {
            setVerboseLogging(settings.verboseLogging)
        }
        // Dispatch the desired backend; the effective value comes back via the RENDER_BACKEND event once the render thread creates the context,
        // so no optimistic write here, or the UI would show 'switched' before a fallback.
        bridge.setRenderBackend(settings.renderBackendMode.nativeCode)
        val effectiveOpts = configurator.resolveEffectiveOptions(
            userOptions = userOptions,
            settings = settings,
        )
        store.update {
            it.copy(
                hdrOutputMode = hdrOutput,
                toneMappingAlgorithm = toneMapping,
                highQualityRendering = highQuality,
                deband = settings.deband,
                debandStrength = settings.debandStrengthLevel,
                deinterlace = settings.deinterlace,
                interpolation = effectiveOpts["interpolation"] == "yes",
                audioPassthrough = !effectiveOpts["audio-spdif"].isNullOrBlank(),
                // Record what was asked for. `hwdec-current` is empty until a decoder actually
                // runs, so a pipeline that dies before that has no other source for this fact.
                hwdecRequested = effectiveOpts[MpvOption.HWDEC.key].orEmpty(),
            )
        }
        if (isInitialized.get()) {
            configurator.applyRuntimeUpdate(bridge, settings, userOptions)
            _engineCoreInfo.value = _engineCoreInfo.value.copy(
                rejectedMpvOptions = configurator.lastRejectedUserOptions,
            )
            subsystems.forEach {
                it.onConfigChanged(
                    previousSettings = previousState.settings,
                    newSettings = settings,
                    previousUserOptions = previousState.userOptions,
                    newUserOptions = userOptions
                )
            }
        } else {
            playback.clearRequestedHwdec()
            store.update {
                it.copy(
                    nightMode = settings.nightMode,
                    stereoDownmix = settings.stereoDownmix,
                    audioNormalizeDownmix = settings.audioNormalizeDownmix,
                    dialogueBoost = settings.dialogueBoost,
                    headphoneCrossfeed = settings.headphoneCrossfeed,
                    audioChannelMode = AudioChannelMode.fromKey(settings.audioChannelMode),
                    equalizerGains = audio.normalizeEqualizerGains(settings.equalizerGains),
                    subtitleScale = settings.subtitleScale.coerceIn(0.5, 3.0),
                    subtitlePositionPercent = settings.subtitlePositionPercent.coerceIn(0L, 100L),
                    secondarySubPositionPercent = settings.secondarySubtitlePositionPercent.coerceIn(0L, 100L),
                    subAssOverrideMode = settings.subAssOverrideLevel,
                    subtitleCodepage = settings.subtitleCodepage.trim().ifBlank { SUBTITLE_CODEPAGE_AUTO },
                    subtitleColor = settings.subtitleColor.trim().ifBlank { SUBTITLE_COLOR_WHITE },
                    subtitleBorderSize = (Math.round(settings.subtitleBorderSize * 10.0) / 10.0).coerceIn(0.0, 6.0),
                    subtitleBackColor = settings.subtitleBackColor.trim().ifBlank { SUBTITLE_BACK_COLOR_TRANSPARENT },
                )
            }
            configurator.updateConfig(userOptions, settings)
        }
    }

    fun updateSettings(
        settings: UserSettings = configurator.currentState.settings,
        userOptions: Map<String, String> = configurator.currentState.userOptions
    ) = configure(userOptions, settings)

    /**
     * Statelessly preloads native shared libraries without creating an mpv context or racing
     * against initial DataStore / `mpv.conf` configuration loading.
     */
    override fun preloadLibraries() {
        bridge.preloadLibraries()
    }

    /**
     * Optional pre-warming for native core before media load or surface attachment.
     */
    override fun warmUp() {
        ensureNativeInitialized()
    }

    internal fun ensureNativeInitialized() {
        if (isInitialized.compareAndSet(false, true)) {
            if (!engineJob.isActive) {
                engineJob = SupervisorJob()
                engineScope = CoroutineScope(engineJob + defaultDispatcher)
            }
            try {
                // A prior release() sticks requestPlay() off until the audio focus manager is
                // reset - its contract says re-initialization clears it. Dropping this call made
                // every post-release load open paused with playback permanently suppressed.
                playback.resetAudioFocus()
                // The real bridge requires the application context; only fakes accept null.
                bridge.create(context)
                val activeState = configurator.currentState
                bridge.setRenderBackend(activeState.settings.renderBackendMode.nativeCode)
                configurator.applyInitial(bridge, activeState.userOptions, activeState.settings)
                _engineCoreInfo.value = _engineCoreInfo.value.copy(
                    rejectedMpvOptions = configurator.lastRejectedUserOptions,
                )
                displayRefreshRateProvider()?.let { rate ->
                    geometry.updateDisplayRefreshRate(rate)
                }
                subsystems.forEach { it.registerObservers() }
                observePlaybackEvents()
                observeDiagnosticsDemand()
                observeTimelineDemand()
                bridge.init()
                refreshEngineCoreInfo()
                subsystems.forEach { it.onEngineInitialized(activeState.settings, activeState.userOptions) }
            } catch (t: Throwable) {
                dev.gyro.engine.trace.EngineLog.e("GyroPlayerEngine", "Failed to initialize GyroPlayerEngine", t)
                engineJob.cancel()
                isInitialized.set(false)
            }
        } else {
            configurator.upgradeIfDefaultsOnly(bridge, configurator.currentState.userOptions, configurator.currentState.settings)
        }
    }

    private fun observeDiagnosticsDemand() = engineScope.launch {
        store.hasDiagnosticsSubscribersFlow.collect { active ->
            if (isInitialized.get()) {
                playback.setDiagnosticsObservationActive(active)
            }
        }
    }

    private fun observeTimelineDemand() {
        engineScope.launch {
            kotlinx.coroutines.flow.combine(
                timeline.hasTimePosSubscribersFlow,
                store.select { it.abLoopASeconds >= 0.0 && it.abLoopBSeconds > it.abLoopASeconds },
            ) { hasSub, hasAbLoop -> hasSub || hasAbLoop }
                .collect {
                    if (isInitialized.get()) {
                        timeline.syncTimePosObservation()
                    }
                }
        }
        engineScope.launch {
            timeline.hasBufferedPosSubscribersFlow.collect { active ->
                if (isInitialized.get()) {
                    timeline.setBufferedPosObservationActive(active)
                }
            }
        }
    }

    private fun observePlaybackEvents() = engineScope.launch(
        Dispatchers.Unconfined,
        start = CoroutineStart.UNDISPATCHED
    ) {
        bridge.events.collect { event ->
            // Record native FILE_LOADED before entering the serial eventWorkQueue so a wedged
            // synchronous property read ahead of it cannot hide that decoding actually began.
            if (event is MpvEvent.Lifecycle && event.id == MpvNativeBridge.Event.FILE_LOADED) {
                loadCoordinator.onNativeFileLoaded(event.epoch)
            }
            // The pump resumes this collector inline, and the handlers below read mpv
            // (track-list, video-out-params, hwdec-current). A blocked read on the pump would stop
            // every later event — including the one that explains the failure — so delivery only
            // enqueues there. Off the pump (unit tests, fakes) handling stays synchronous.
            if (EventDelivery.isDelivering) {
                eventWorkQueue.execute { dispatchPlaybackEvent(event) }
            } else {
                dispatchPlaybackEvent(event)
            }
        }
    }

    private fun dispatchPlaybackEvent(event: MpvEvent) {
        // The render backend is a 'render context level' fact, not tied to one load: it must be synced before the epoch gate.
        // Otherwise a new episode or cold start advances the epoch and this event is dropped as stale, even though it is sent only once
        // when the context is created and never again, leaving the UI stuck on the old backend/failure state forever.
        if (event is MpvEvent.Lifecycle && event.id == MpvNativeBridge.Event.RENDER_BACKEND) {
            syncActiveRenderBackend()
            // Context created (or failure confirmed): release the first load waiting on it.
            // If go-next creates its context slower than loadfile is dispatched, vo initialization fails and rearm retries once (black frame).
            loadCoordinator.onRenderContextReady()
        }
        // Re-check epoch after any async hop through eventWorkQueue: a newer load/stop may have
        // advanced the epoch while this event was queued behind a slow mpv property read.
        if (event.epoch < bridge.currentEpoch()) return
        store.batch {
            subsystems.forEach { it.onEvent(event) }
        }
    }

    private fun refreshEngineCoreInfo() {
        // Use the same read path as events: events can be lost when 'the VM was not ready at emit time' or 'the collector had not subscribed',
        // so a cold start / engine rebuild needs this level-triggered read-back to restore backend facts.
        syncActiveRenderBackend()
        _engineCoreInfo.value = _engineCoreInfo.value.copy(isNativeInitialized = true)
    }

    private fun syncActiveRenderBackend() {
        // Read the whole batch of backend facts in one go. Previously four sequential reads in 'error-first' order relied on native write ordering
        // for snapshot consistency; reads and writes now share one native lock, so read order no longer affects correctness.
        // mpv error codes are negative, so > 0 cannot be used, otherwise failures are always treated as 'no pending failure'.
        val facts = bridge.getRenderBackendFacts()
        val failureCode = facts.errorCode.takeIf { it != 0 }
        val active = RenderBackendMode.fromNativeCode(facts.active)
        val attempted = RenderBackendMode.fromNativeCode(facts.attempted)

        // The single write point: the two fields below are only derived views of this snapshot and must not be written separately.
        _renderBackendState.value = RenderBackendState(
            active = active,
            failure = failureCode?.let { RenderBackendFailure(errorCode = it, attempted = attempted) },
        )
        if (_engineCoreInfo.value.activeRenderBackend != active) {
            _engineCoreInfo.value = _engineCoreInfo.value.copy(activeRenderBackend = active)
        }
        if (store.current.activeRenderBackend != active) {
            store.update { it.copy(activeRenderBackend = active) }
        }
    }

    // =========================================================================
    // Playback Controls
    // =========================================================================

    override fun play() = playback.play()
    override fun pause() = playback.pause()
    private fun sessionDefaultSpeed(): Float =
        configurator.currentState.userOptions.entries
            .firstOrNull { it.key.trim().equals("speed", ignoreCase = true) }
            ?.value?.trim()?.toDoubleOrNull()?.coerceIn(0.25, 4.0)?.toFloat()
            ?: 1.0f

    override fun stop() {
        val defaultSpeed = sessionDefaultSpeed()
        playback.pause()
        playback.abandonAudioFocus()
        loadCoordinator.stop(sendStopCommand = isInitialized.get())
        if (isInitialized.get()) {
            abLoop.clearLoop()
            playback.setSpeed(defaultSpeed)
        }
        store.batch {
            store.update {
                it.copy(
                    session = SessionPhase.Idle,
                    error = null,
                    playbackState = PlaybackState.IDLE,
                    isPlaying = false,
                    currentUri = null,
                    mediaTitle = "",
                    durationMs = 0L,
                    speed = defaultSpeed,
                )
            }
            subsystems.forEach { subsystem ->
                if (subsystem !== playback) {
                    subsystem.reset()
                }
            }
        }
    }
    override fun togglePlayPause() = playback.togglePlayPause()
    override fun setSpeed(speed: Float) = playback.setSpeed(speed)
    override fun setHwdec(mode: HwdecMode) = playback.setHwdec(mode)
    override fun abandonAudioFocus() = playback.abandonAudioFocus()

    override fun seekTo(positionMs: Long) = timeline.seekTo(positionMs)
    override fun seekRelative(offsetMs: Long) = timeline.seekRelative(offsetMs)
    override fun frameStep(forward: Boolean) {
        if (!timeline.isFileLoaded) return
        playback.beginFrameStep()
        timeline.frameStep(forward)
    }
    override fun seekToChapter(index: Int) = timeline.seekToChapter(index)

    override fun setAbLoopA(seconds: Double) = abLoop.setLoopA(seconds)
    override fun setAbLoopB(seconds: Double) = abLoop.setLoopB(seconds)
    override fun clearAbLoop() {
        if (isInitialized.get()) {
            abLoop.clearLoop()
        } else {
            abLoop.reset()
        }
    }

    fun setResizeMode(mode: dev.gyro.engine.model.ResizeMode) = geometry.setResizeMode(mode)
    fun setVolume(volume: Int) = audio.setSoftwareVolume(volume.toDouble())
    fun setAudioPassthrough(enabled: Boolean) = audio.setAudioPassthrough(enabled)

    // =========================================================================
    // Media Loading & Surface Lifecycle
    // =========================================================================

    override fun load(item: MediaItem) = loadCoordinator.load(item)

    fun load(
        target: String,
        startPositionMs: Long = 0L,
        displayTitle: String? = null,
        initialDurationMs: Long = 0L,
        initialWidth: Int = 0,
        initialHeight: Int = 0,
        httpHeaders: Map<String, String> = emptyMap()
    ) = load(
        MediaItem(
            target = target,
            title = displayTitle,
            startPositionMs = startPositionMs,
            initialDurationMs = initialDurationMs,
            initialWidth = initialWidth,
            initialHeight = initialHeight,
            httpHeaders = httpHeaders
        )
    )

    override fun load(
        uri: Uri,
        startPositionMs: Long,
        displayTitle: String?,
        initialDurationMs: Long,
        initialWidth: Int,
        initialHeight: Int,
        httpHeaders: Map<String, String>
    ) = load(
        MediaItem(
            uri = uri,
            title = displayTitle,
            startPositionMs = startPositionMs,
            initialDurationMs = initialDurationMs,
            initialWidth = initialWidth,
            initialHeight = initialHeight,
            httpHeaders = httpHeaders
        )
    )

    override val isBackgroundPlaybackAllowed: Boolean
        get() = loadCoordinator.isBackgroundPlaybackAllowed

    override fun setBackgroundPlaybackAllowed(allowed: Boolean) =
        loadCoordinator.setBackgroundPlaybackAllowed(allowed)

    fun attachSurface(surface: Surface) {
        ensureNativeInitialized()
        loadCoordinator.attachSurface(surface)
    }
    fun attachSurface(surfaceToken: Any = Any()) {
        ensureNativeInitialized()
        loadCoordinator.attachSurface(surfaceToken)
    }
    fun detachSurface() {
        loadCoordinator.detachSurface(null)
    }
    fun detachSurface(surface: Surface?) = loadCoordinator.detachSurface(surface)
    fun detachSurface(surface: Any? = null) = loadCoordinator.detachSurface(surface)
    fun redraw() = loadCoordinator.redraw()

    /**
     * Rebuilds the render surface after the view switched its buffer format (8-bit <-> 10-bit).
     *
     * HDR is decided per file, long after the surface was first attached, so the PQ colourspace
     * can only be applied by recreating the window surface once the new format is in effect.
     */
    fun requestSurfaceRebuild() {
        if (isInitialized.get()) bridge.rebuildSurface()
    }

    override suspend fun queryMediaInfo(
        fallbackTitle: String,
        fallbackUri: String,
        fallbackSize: Long
    ): MediaInfo = withContext(ioDispatcher) {
        MediaInfoExtractor.extract(
            bridge = bridge,
            store = store,
            videoDimensions = geometry.videoDimensions.value,
            durationMs = durationMs.value,
            fallbackTitle = fallbackTitle,
            fallbackUri = fallbackUri,
            fallbackSize = fallbackSize
        )
    }

    override suspend fun captureScreenshot(
        includeSubtitles: Boolean,
    ): Bitmap? = withContext(ioDispatcher) {
        if (!isInitialized.get()) return@withContext null
        val rawWidth = (bridge.getPropertyLong("video-out-params/dw")
            ?: bridge.getPropertyLong("dwidth")
            ?: geometry.videoDimensions.value.width.toLong()).toInt()
        val rawHeight = (bridge.getPropertyLong("video-out-params/dh")
            ?: bridge.getPropertyLong("dheight")
            ?: geometry.videoDimensions.value.height.toLong()).toInt()
        val (targetWidth, targetHeight) = clampScreenshotDimensions(rawWidth, rawHeight)
            ?: return@withContext null
        val bitmap = createBitmap(targetWidth, targetHeight)
        if (!bridge.captureFrameIntoBitmap(bitmap, includeSubtitles)) {
            bitmap.recycle()
            return@withContext null
        }
        bitmap
    }

    private fun clampScreenshotDimensions(
        width: Int,
        height: Int,
        maxDim: Int = 4096,
    ): Pair<Int, Int>? {
        if (width <= 0 || height <= 0 || maxDim <= 0) return null
        val longest = maxOf(width, height)
        if (longest <= maxDim) return width to height
        val scale = maxDim.toDouble() / longest.toDouble()
        val w = Math.round(width * scale).toInt().coerceAtLeast(1)
        val h = Math.round(height * scale).toInt().coerceAtLeast(1)
        return w to h
    }

    override fun getDiagnosticLogs(): String {
        val kotlinLogs = dev.gyro.engine.trace.EngineLog.snapshot()
        val nativeLogs = bridge.getNativeLogs()
        return buildString {
            if (kotlinLogs.isNotBlank()) {
                appendLine("=== Engine (Kotlin) ===")
                appendLine(kotlinLogs)
            }
            if (nativeLogs.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                appendLine("=== Native / mpv ===")
                append(nativeLogs)
            }
        }.trimEnd()
    }

    override fun clearDiagnosticLogs() {
        dev.gyro.engine.trace.EngineLog.clear()
        bridge.clearNativeLogs()
    }

    override fun setVerboseLogging(enabled: Boolean) {
        bridge.setNativeLogLevel(if (enabled) "v" else "info")
    }

    override fun getGpuRendererName(): String {
        return runCatching { bridge.getGpuRenderer() }
            .getOrDefault("")
            .takeUnless { it.isBlank() || it == "unknown" }
            .orEmpty()
    }

    override fun refreshSubtitleFonts() {
        trackManager.clearMissingSubtitleFonts()
        if (!isInitialized.get()) return
        val fontsDir = context?.let {
            runCatching { File(it.filesDir, SUBTITLE_FONTS_DIR_NAME).apply { mkdirs() }.absolutePath }
                .getOrNull()
        }
        if (!fontsDir.isNullOrBlank()) {
            bridge.setPropertyString(MpvOption.SUB_FONTS_DIR.key, fontsDir)
        }
        val activeSid = store.current.tracks
            .firstOrNull { it.type == dev.gyro.engine.model.TrackType.SUBTITLE && it.isSelected }
            ?.id
        if (activeSid != null && activeSid > 0) {
            bridge.setPropertyString("sid", activeSid.toString())
            bridge.command(arrayOf("sub-reload"))
        }
    }

    override fun observeAudioPassthroughStatus(
        enabled: kotlinx.coroutines.flow.Flow<Boolean>,
    ): kotlinx.coroutines.flow.Flow<dev.gyro.core.model.AudioPassthroughStatus> =
        audio.observeAudioPassthroughStatus(enabled)

    override fun release() {
        engineJob.cancel()
        eventWorkQueue.clear()
        metadataWorkQueue.clear()
        audio.release()
        loadCoordinator.release()
        store.batch {
            store.update {
                it.copy(
                    session = SessionPhase.Idle,
                    error = null,
                    playbackState = PlaybackState.IDLE,
                    isPlaying = false,
                    currentUri = null,
                    activeRenderBackend = EngineCoreInfo().activeRenderBackend,
                )
            }
            subsystems.forEach { it.reset() }
        }
        // Backend facts belong to this session's render context; keeping them flashes the previous failure card on the next player entry.
        // Only reset session-scoped fields and keep mpvVersion: replacing with defaults would clear it and this class has no backfill path
        // (the version is filled in by EngineCoreInfoProvider further out; it should not be erased here).
        _renderBackendState.value = RenderBackendState()
        _engineCoreInfo.value = _engineCoreInfo.value.copy(
            activeRenderBackend = RenderBackendState().active,
            isNativeInitialized = false,
        )
        isInitialized.set(false)
        bridge.destroy()
    }
}

internal fun parseTextSubtitleTrackList(raw: String): List<EmbeddedSubtitleTrack> =
    raw.lineSequence()
        .mapNotNull { line ->
            val trimmed = line.trimEnd('\r')
            if (trimmed.isBlank()) return@mapNotNull null
            val parts = trimmed.split('\t')
            if (parts.size < 2) return@mapNotNull null
            val ordinal = parts[0].toIntOrNull() ?: return@mapNotNull null
            val codec = parts[1].trim().ifBlank { "text" }
            val language = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
            val title = parts.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }
            EmbeddedSubtitleTrack(
                ordinal = ordinal,
                codec = codec,
                language = language,
                title = title,
            )
        }
        .toList()
