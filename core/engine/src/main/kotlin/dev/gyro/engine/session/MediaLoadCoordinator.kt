package dev.gyro.engine.session

import android.net.Uri
import android.view.Surface
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.audio.AudioEffectsController
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.engine.media.MediaResourceResolver
import dev.gyro.engine.media.ResolvedMediaSource
import dev.gyro.engine.media.resolveVideoMimeType
import dev.gyro.engine.config.DecoderResolver
import dev.gyro.engine.config.HwdecDecision
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.toFact
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.trace.EngineLog
import dev.gyro.engine.trace.SwitchTrace
import dev.gyro.engine.tuning.SyncTuningController
import dev.gyro.engine.video.VideoGeometryCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import dev.gyro.engine.config.MpvOption
import dev.gyro.engine.config.MpvOptionConfigurator

/**
 * Coordinates media resolution, asynchronous queueing while awaiting Surface attachment,
 * and dispatching the `loadfile` command to mpv with appropriate resume timestamps.
 *
 * Session identity: the epoch is owned by the native bridge (Rust `G_SESSION_EPOCH` is the
 * single authority). This coordinator never caches it — every freshness check re-reads
 * `bridge.currentEpoch()` — so an in-flight resolve/submit can never mistake a stale epoch
 * for the current session even if another caller (e.g. the background service) advanced the
 * session concurrently.
 */
class MediaLoadCoordinator(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore,
    private val resolver: MediaResourceResolver,
    private val timeline: PlaybackTimelineController,
    private val geometry: VideoGeometryCoordinator,
    private val audio: AudioEffectsController,
    private val tuning: SyncTuningController,
    private val playbackController: PlaybackLifecycleController,
    private val coroutineScope: () -> CoroutineScope,
    private val ensureInitialized: () -> Unit,
    private val configurator: MpvOptionConfigurator,
    private val remoteResolver: RemoteMediaResolver? = null,
    private val context: android.content.Context? = null,
    /** Single owner of "which decoder does this load ask for"; see [DecoderResolver]. */
    private val decoderResolver: DecoderResolver = DecoderResolver(),
    /** Publishes observations to the session layer; the engine never acts on them itself. */
    private val emitFact: (PlaybackFact) -> Unit = {},
    private val isMeteredNetworkProvider: (() -> Boolean)? = null,
) {

    companion object {
        private const val TAG = "MediaLoadCoordinator"

        /** Fallback when the context-ready event is lost: prefer the old behavior over hanging the queue forever. */
        private const val RENDER_CONTEXT_TIMEOUT_MS = 600L
    }

    private val targetResolver = dev.gyro.engine.media.MediaTargetResolver(resolver, remoteResolver)

    private val surfaceLock = Any()

    @Volatile
    var isSurfaceAttached: Boolean = false
        private set

    @Volatile
    var requestedTitle: String = ""
        private set

    private var attachedSurfaceRef: Any? = null

    @Volatile
    private var pendingSource: ResolvedMediaSource? = null

    @Volatile
    private var pendingStartMs: Long = 0L

    @Volatile
    private var pendingLabel: String = ""

    @Volatile
    private var pendingEpoch: Long = 0L
    /** Attached but mpv_render_context not ready yet: loadfile must wait for the RENDER_BACKEND event. */
    private var awaitingRenderContext = false
    private var renderContextTimeoutJob: Job? = null
    private var pendingOptions: List<Pair<String, String>> = emptyList()

    /**
     * Decoder decision of the load in flight, read again when that load is finally submitted.
     *
     * A load that parks until the surface arrives is submitted later, and the value it reports has
     * to keep describing *this* file: recomputing it at submit time would read whatever the engine
     * was configured with since, which is exactly how a previous file's decoder leaked forward.
     */
    @Volatile
    private var loadDecoder: HwdecDecision? = null

    @Volatile
    private var currentLoadJob: Job? = null

    @Volatile
    private var hasExternalHttpHeaders: Boolean = false

    @Volatile
    var activeHttpHeaderFields: String? = null
        private set

    @Volatile
    private var nativeFileLoadedEpoch: Long = -1L

    /** Records that native `FILE_LOADED` arrived for [epoch] before queued event handlers run. */
    fun onNativeFileLoaded(epoch: Long) {
        nativeFileLoadedEpoch = epoch
    }

    private fun discardPending() {
        synchronized(surfaceLock) {
            pendingSource?.close()
            pendingSource = null
            pendingLabel = ""
            pendingEpoch = 0L
        }
    }

    fun load(item: MediaItem) {
        val target = item.target.ifBlank { item.uri?.toString().orEmpty() }
        val effectiveUri = item.uri ?: if (target.startsWith("content://")) {
            runCatching { target.toUri() }.getOrNull()
        } else {
            null
        }
        // Ensure the native engine exists BEFORE this load captures its epoch. Lazy init runs
        // reset_engine_lifecycle_state, which advances the native epoch counter; bumping first
        // would make the very first load after create trail the native counter (observed on
        // device: LOAD_URI epoch=1 while the first-frame signal fired with epoch=2), leaving the
        // Kotlin mirror and Rust authority out of sync for that session. Idempotent (CAS).
        ensureInitialized()
        val epoch = bridge.nextEpoch()
        val decoder = resolveDecoder(item)
        loadDecoder = decoder
        val extraOptions = buildList {
            addAll(decoder.toPerFileOptions())
            // libmpv executes reset-on-next-file on every loadfile before applying per-file options;
            // re-emitting active delays here prevents real libmpv from resetting them back to baseline.
            if (item.isRecoveryReload) {
                addAll(recoveryDelayOptions())
            }
        }
        beginLoad(
            target = target,
            title = item.title,
            startPositionMs = item.startPositionMs,
            uri = item.uri,
            effectiveUri = effectiveUri,
            initialDurationMs = item.initialDurationMs,
            initialWidth = item.initialWidth,
            initialHeight = item.initialHeight,
            httpHeaders = item.httpHeaders,
            epoch = epoch,
            isRecoveryReload = item.isRecoveryReload,
        )

        currentLoadJob?.cancel()
        discardPending()

        if (targetResolver.needsResolution(effectiveUri, target)) {
            currentLoadJob = launchAsyncSourceResolve(item, target, effectiveUri, epoch, extraOptions)
        } else {
            submitOrQueue(
                source = ResolvedMediaSource(target),
                startPositionMs = item.startPositionMs,
                label = target,
                epoch = epoch,
                extraOptions = extraOptions,
            )
        }
    }

    private fun launchAsyncSourceResolve(
        item: MediaItem,
        target: String,
        effectiveUri: Uri?,
        jobEpoch: Long,
        extraOptions: List<Pair<String, String>>,
    ): Job = coroutineScope().launch {
        var owned: ResolvedMediaSource? = null
        try {
            val resolved = targetResolver.resolve(item, target, effectiveUri)
            owned = resolved
            SwitchTrace.log("RESOLVE_PATH_DONE", "target=${resolved.targetDescription}, epoch=$jobEpoch")
            if (jobEpoch == bridge.currentEpoch()) {
                submitOrQueue(
                    source = resolved,
                    startPositionMs = item.startPositionMs,
                    label = target,
                    epoch = jobEpoch,
                    extraOptions = extraOptions,
                )
                owned = null
            } else {
                EngineLog.i(TAG, "load: resolved target for expired epoch $jobEpoch (current=${bridge.currentEpoch()}), discarding")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            synchronized(surfaceLock) {
                if (jobEpoch == bridge.currentEpoch()) {
                    EngineLog.e(TAG, "load: cannot resolve $target", t)
                    val error = PlaybackErrorClassifier.fromSourceOpenFailure(t)
                    store.update {
                        if (jobEpoch != bridge.currentEpoch()) {
                            it
                        } else {
                            it.copy(
                                session = SessionPhase.Failed(target, error),
                                error = error,
                                playbackState = PlaybackState.ERROR,
                            )
                        }
                    }
                    emitFact(error.toFact(""))
                }
            }
        } finally {
            owned?.close()
        }
    }

    private fun recoveryDelayOptions(): List<Pair<String, String>> {
        val snapshot = store.current
        return listOf(
            "sub-delay" to String.format(Locale.US, "%.3f", snapshot.subtitleDelaySec),
            "secondary-sub-delay" to String.format(Locale.US, "%.3f", snapshot.secondarySubDelaySec),
            "audio-delay" to String.format(Locale.US, "%.3f", snapshot.audioDelaySec),
        )
    }

    /**
     * Sizes the demuxer cache for the target that is about to be loaded, as per-file options.
     *
     * Sized from three dimensions: source (local vs LAN/NAS vs public stream), network metering
     * (conserves mobile data) and device RAM tier.
     *
     * These used to be global writes on every load (option + property, six blocking FFI calls):
     * `mpv_set_option_string` is inert after `mpv_initialize()`, and the property writes also
     * applied to the previous file's demuxer. As per-file options they are scoped to this single
     * `loadfile`, never touch the running session, and add no FFI call before the command.
     */
    private fun demuxerCacheOptions(target: String): List<Pair<String, String>> {
        val userOptionKeys = configurator.currentState.userOptions.keys
            .mapTo(HashSet()) { it.trim().lowercase() }
        val allocation = DemuxerCacheEvaluator.evaluate(
            target = target,
            context = context,
            explicitMetered = isMeteredNetworkProvider?.invoke(),
        )
        return buildList {
            if (MpvOption.DEMUXER_MAX_BYTES.key !in userOptionKeys) {
                add(MpvOption.DEMUXER_MAX_BYTES.key to allocation.forwardBytes.toString())
            }
            if (MpvOption.DEMUXER_MAX_BACK_BYTES.key !in userOptionKeys) {
                add(MpvOption.DEMUXER_MAX_BACK_BYTES.key to allocation.backBytes.toString())
            }
            if (MpvOption.DEMUXER_READAHEAD_SECS.key !in userOptionKeys) {
                add(MpvOption.DEMUXER_READAHEAD_SECS.key to allocation.readaheadSecs.toString())
            }
        }
    }

    private fun applyHttpHeaders(headers: Map<String, String>) {
        if (headers.isEmpty()) {
            if (!hasExternalHttpHeaders) return
            restoreBaselineHttpHeaders()
            return
        }

        var userAgent: String? = null
        var referrer: String? = null
        val customLines = mutableListOf<String>()
        for ((rawKey, rawValue) in headers) {
            val key = rawKey.replace("\r", "").replace("\n", "").trim()
            if (key.isEmpty()) continue
            val value = rawValue.replace("\r", "").replace("\n", "").trim()
            when {
                key.equals("user-agent", ignoreCase = true) -> userAgent = value
                key.equals("referer", ignoreCase = true) ||
                    key.equals("referrer", ignoreCase = true) -> referrer = value
                else -> customLines += "$key: $value"
            }
        }

        if (userAgent == null && referrer == null && customLines.isEmpty()) {
            if (hasExternalHttpHeaders) restoreBaselineHttpHeaders()
            return
        }

        val baseline = configurator.resolveEffectiveOptions()
        bridge.setPropertyString(
            MpvOption.USER_AGENT.key,
            userAgent ?: baseline[MpvOption.USER_AGENT.key].orEmpty()
        )
        bridge.setPropertyString(
            "referrer",
            referrer ?: baseline["referrer"].orEmpty()
        )
        val headerFieldsValue = if (customLines.isNotEmpty()) {
            // Length-prefixed mpv string-list syntax avoids delimiter collisions inside cookies/URLs.
            customLines.joinToString(",") { line ->
                val byteLen = line.toByteArray(Charsets.UTF_8).size
                "%$byteLen%$line"
            }
        } else {
            baseline["http-header-fields"].orEmpty()
        }
        bridge.setPropertyString("http-header-fields", headerFieldsValue)
        activeHttpHeaderFields = headerFieldsValue.takeIf { it.isNotEmpty() }
        hasExternalHttpHeaders = true
    }

    private fun restoreBaselineHttpHeaders() {
        val baseline = configurator.resolveEffectiveOptions()
        bridge.setPropertyString(MpvOption.USER_AGENT.key, baseline[MpvOption.USER_AGENT.key].orEmpty())
        bridge.setPropertyString("referrer", baseline["referrer"].orEmpty())
        bridge.setPropertyString("http-header-fields", baseline["http-header-fields"].orEmpty())
        activeHttpHeaderFields = null
        hasExternalHttpHeaders = false
    }

    private fun beginLoad(
        target: String,
        title: String?,
        startPositionMs: Long,
        uri: Uri?,
        effectiveUri: Uri? = uri,
        initialDurationMs: Long = 0L,
        initialWidth: Int = 0,
        initialHeight: Int = 0,
        httpHeaders: Map<String, String> = emptyMap(),
        epoch: Long = bridge.currentEpoch(),
        isRecoveryReload: Boolean = false,
    ) {
        SwitchTrace.start("LOAD_URI", "uri=$target, startPos=$startPositionMs, epoch=$epoch")
        ensureInitialized()
        applyHttpHeaders(httpHeaders)

        val activeUri = uri ?: effectiveUri
        store.batch {
            store.update {
                it.copy(
                    session = SessionPhase.Resolving(target, startPositionMs),
                    error = null,
                    currentUri = activeUri,
                    // The active decoder belongs to the previous file until this one decodes; a
                    // stale value here is what made a never-decoded file look like a hardware
                    // failure and trigger a pointless fallback.
                    hwdecCurrent = "",
                )
            }
            geometry.onSwitchStarted(target, startPositionMs, initialWidth, initialHeight)
            if (!isRecoveryReload) {
                audio.reset()
                tuning.reset()
            }
            playbackController.onLoadStarted()
            store.update { it.copy(playbackState = PlaybackState.BUFFERING) }
            timeline.onLoadStarted(startPositionMs, initialDurationMs)

            requestedTitle = title?.trim().orEmpty()
            val urlTitle = MediaUrlTitleExtractor.extractFromUrl(target)
            val resolvedTitle = requestedTitle.ifBlank {
                urlTitle
                    ?: target.takeIf {
                        it.contains("://") &&
                            !it.startsWith("fdclose://") &&
                            !it.startsWith("content://")
                    }?.let { MediaUrlTitleExtractor.extractPathLeaf(it) }
                    ?: (activeUri?.lastPathSegment ?: target.substringAfterLast('/').substringAfterLast('\\'))
                        .takeIf { candidate -> candidate.isNotBlank() && !candidate.startsWith("fdclose://") }
                        .orEmpty()
            }
            store.update { it.copy(mediaTitle = resolvedTitle) }
            bridge.setPropertyString("force-media-title", requestedTitle.ifBlank { urlTitle.orEmpty() })
        }
        SwitchTrace.log("SHUTTER_ARMED", "firstFrame=false, geometryReady=false")
    }

    @Volatile
    var isBackgroundPlaybackAllowed: Boolean = false
        private set

    fun setBackgroundPlaybackAllowed(allowed: Boolean) {
        synchronized(surfaceLock) {
            isBackgroundPlaybackAllowed = allowed
            if (allowed) {
                flushPendingSourceOnSurfaceReady()
            }
        }
    }

    /** Outcome of the one admission decision every submit path goes through. */
    @VisibleForTesting
    internal enum class Admission {
        /** Resources and intent both hold: the source may be handed to `loadfile` now. */
        SUBMIT,

        /** A resource is missing but the intent still stands: keep the source and wait. */
        WAIT,

        /** The intent is gone (stale epoch): drop the source instead of waiting for it. */
        DISCARD,
    }

    /**
     * The single admission decision point for queued and immediate loads.
     *
     * The two inputs answer opposite questions and therefore recover in opposite ways: a missing
     * resource (surface, background permission) can only be waited out, while a broken intent
     * (stale epoch) can only be dropped. Flattening both into one boolean is what left detach
     * ambiguous — it had to guess whether the surface leaving meant "wait for the next attach" or
     * "this load is void", and the two guesses produced different bugs.
     *
     * `renderContextReady` is deliberately not an input: it gates a *flush* rather than a
     * *decision*, because a headless background load has no surface and needs no render context.
     * [flushPendingOrAwaitRenderContext] owns that wait.
     */
    @VisibleForTesting
    internal fun admit(
        loadEpoch: Long,
        currentEpoch: Long,
        surfaceAttached: Boolean,
        backgroundAllowed: Boolean,
    ): Admission = when {
        loadEpoch != currentEpoch -> Admission.DISCARD
        !surfaceAttached && !backgroundAllowed -> Admission.WAIT
        else -> Admission.SUBMIT
    }

    private fun submitOrQueue(
        source: ResolvedMediaSource,
        startPositionMs: Long,
        label: String,
        epoch: Long = bridge.currentEpoch(),
        extraOptions: List<Pair<String, String>> = emptyList(),
    ) {
        synchronized(surfaceLock) {
            when (admit(epoch, bridge.currentEpoch(), isSurfaceAttached, isBackgroundPlaybackAllowed)) {
                Admission.DISCARD -> {
                    EngineLog.i(TAG, "submitOrQueue: dropping obsolete load for epoch $epoch (current=${bridge.currentEpoch()})")
                    source.close()
                }
                Admission.WAIT -> {
                    EngineLog.i(TAG, "load: surface not attached yet, queueing $label (epoch=$epoch)")
                    discardPending()
                    pendingSource = source
                    pendingStartMs = startPositionMs
                    pendingLabel = label
                    pendingEpoch = epoch
                    pendingOptions = extraOptions
                    store.batch {
                        store.update {
                            it.copy(
                                playbackState = PlaybackState.BUFFERING,
                                session = SessionPhase.AwaitingSurface(label, startPositionMs)
                            )
                        }
                    }
                }
                Admission.SUBMIT ->
                    submit(source, startPositionMs, label, epoch = epoch, extraOptions = extraOptions)
            }
        }
    }

    /**
     * Hands a source to `loadfile`.
     *
     * Both call sites reach here only after [admit] returned [Admission.SUBMIT], so the epoch is
     * not re-checked. Keeping a second gate here would let a bug in the first one hide behind a
     * passing second one — the admission decision is meant to have exactly one home.
     */
    private fun submit(
        source: ResolvedMediaSource,
        startPositionMs: Long,
        label: String,
        epoch: Long = bridge.currentEpoch(),
        extraOptions: List<Pair<String, String>> = emptyList(),
    ) {
        EngineLog.i(TAG, "submit: ENTER epoch=$epoch, label=$label")
        val target = source.takeTargetUrl()
        // Report the decoder this load actually asks for, in priority order: a per-file option for
        // this file, a decoder the user (or a recovery decision) switched on at runtime, and only
        // then this load's own decision. Leaving the previous file's value in place is what let a
        // forced-software file make the next one look like it was already decoding in software.
        val requestedHwdec = extraOptions.firstOrNull { it.first == MpvOption.HWDEC.key }?.second
            ?: playbackController.requestedHwdec
            ?: loadDecoder?.value
        if (requestedHwdec != null) {
            store.update { it.copy(hwdecRequested = requestedHwdec) }
        }
        SwitchTrace.log("LOAD_COMMAND_ISSUED", "url=$target, isSurfaceAttached=$isSurfaceAttached, epoch=$epoch")
        EngineLog.i(TAG, "submit: url=$target, startPositionMs=$startPositionMs, epoch=$epoch")
        store.batch {
            timeline.onLoadCommandIssued()
            store.update {
                it.copy(
                    playbackState = PlaybackState.BUFFERING,
                    session = SessionPhase.Submitting(label, startPositionMs)
                )
            }
        }
        val startSeconds = startPositionMs / 1000.0
        val startOpt = if (startPositionMs > 0L) {
            "start=+${String.format(Locale.US, "%.3f", startSeconds)}"
        } else {
            null
        }
        // Per-file mpv options (comma-separated key=value pairs). Values must be comma-free,
        // which holds for the auth headers / TLS flags injected by the remote resolver.
        // Cache sizing is applied here, once for every path (direct / content / remote), so no
        // load can escape it and no global write can leak into the running session.
        val allOptions = buildList {
            val seen = HashSet<String>()
            (source.perFileOptions + demuxerCacheOptions(label) + extraOptions).forEach { (key, value) ->
                if (seen.add(key)) add(key to value)
            }
        }
        val perFile = allOptions.joinToString(",") { (key, value) -> "$key=$value" }
        val mergedOptions = listOfNotNull(startOpt, perFile.takeIf { it.isNotEmpty() })
            .joinToString(",")
        val loadArgs = if (mergedOptions.isNotEmpty()) {
            arrayOf("loadfile", target, "replace", "0", mergedOptions)
        } else {
            arrayOf("loadfile", target, "replace")
        }
        bridge.command(loadArgs)
        playbackController.play()
    }

    /**
     * The decoder decision for [item]: the engine-wide configuration, narrowed to what the codec
     * table says this source can actually run on.
     *
     * Resolution itself lives in [DecoderResolver]; this only feeds it the facts it cannot know
     * (this item's MIME, size, and whether the user pinned a decoder themselves) and records the
     * answer so the reported decoder is never a stale value from a previous file.
     */
    private fun resolveDecoder(item: MediaItem): HwdecDecision {
        val state = configurator.currentState
        val configured = decoderResolver.forConfiguration(state.settings, bridge.isZeroCopySafe())

        // Everything here is best-effort: a resolver, a URI parse or a codec-table query may be
        // unavailable (unit tests, stripped builds) and "no opinion" must never break a load.
        val mime = runCatching {
            val uri = item.uri ?: item.target.takeIf { it.startsWith("content://") }?.toUri()
            resolveVideoMimeType(uri, context?.contentResolver)
        }.getOrNull()
        val decision = decoderResolver.forLoad(
            configured = configured,
            mime = mime,
            width = item.initialWidth,
            height = item.initialHeight,
        )
        EngineLog.i(
            TAG,
            "decoder: value=${decision.value} reason=${decision.reason} mime=$mime " +
                "size=${item.initialWidth}x${item.initialHeight}",
        )
        return decision
    }

    /**
     * The `loadfile` options implied by a decision. Only a decision that *narrows* the engine-wide
     * configuration becomes a per-file option; restating it would pin the decoder to this file for
     * no reason and outlive the evidence that produced it.
     */
    private fun HwdecDecision.toPerFileOptions(): List<Pair<String, String>> =
        if (needsPerFileOption) listOf(MpvOption.HWDEC.key to value) else emptyList()

    fun attachSurface(surface: Surface) {
        synchronized(surfaceLock) {
            attachedSurfaceRef = surface
            isSurfaceAttached = true
            isBackgroundPlaybackAllowed = false
            bridge.attachSurface(surface)
            flushPendingOrAwaitRenderContext()
        }
    }

    fun attachSurface(surfaceToken: Any) {
        synchronized(surfaceLock) {
            if (surfaceToken is Surface) {
                attachSurface(surfaceToken)
                return
            }
            attachedSurfaceRef = surfaceToken
            isSurfaceAttached = true
            isBackgroundPlaybackAllowed = false
            flushPendingOrAwaitRenderContext()
        }
    }

        /**
     * Releases queued loads, but only after `mpv_render_context` is really created.
     *
     * `attachSurface` only posts the command to the render thread: `gpu-next` takes 20+ms to create the context, during which vo
     * is unavailable; dispatching loadfile directly makes vo initialization fail and rearm retry -- and that retry is exactly
     * the black flash on entering the player. The ready signal comes from native's `RENDER_BACKEND` event (sent on both success and failure);
     * it also releases on failure so mpv can report the real error to the UI. The timeout fallback only guards against a lost signal hanging the queue forever.
     */
    private fun flushPendingOrAwaitRenderContext() {
        if (bridge.isRenderContextReady()) {
            cancelRenderContextWait()
            flushPendingSourceOnSurfaceReady()
            return
        }
        awaitingRenderContext = true
        renderContextTimeoutJob?.cancel()
        renderContextTimeoutJob = coroutineScope().launch {
            delay(RENDER_CONTEXT_TIMEOUT_MS)
            synchronized(surfaceLock) {
                if (awaitingRenderContext) {
                    awaitingRenderContext = false
                    renderContextTimeoutJob = null
                    EngineLog.w(TAG, "load: render context 超时未就绪，放行 queued source")
                    flushPendingSourceOnSurfaceReady()
                }
            }
        }
    }

        /**
     * Cancels the wait and resets state. A wait belongs to one surface attachment: on surface detach, stop or release it
     * must be cleared, otherwise the timeout fallback or a late RENDER_BACKEND would release a queued source with no vo.
     * The caller must already hold [surfaceLock].
     */
    private fun cancelRenderContextWait() {
        awaitingRenderContext = false
        renderContextTimeoutJob?.cancel()
        renderContextTimeoutJob = null
    }

    /** Native `RENDER_BACKEND` event arrived: context created (or failed), release queued loads. */
    fun onRenderContextReady() {
        synchronized(surfaceLock) {
            if (!awaitingRenderContext) return
            cancelRenderContextWait()
            flushPendingSourceOnSurfaceReady()
        }
    }

    private fun flushPendingSourceOnSurfaceReady() {
        synchronized(surfaceLock) {
            val source = pendingSource ?: return
            val startMs = pendingStartMs
            val label = pendingLabel
            val epoch = pendingEpoch
            val options = pendingOptions

            when (admit(epoch, bridge.currentEpoch(), isSurfaceAttached, isBackgroundPlaybackAllowed)) {
                // Deliberately kept in the queue: the surface may come back. Dropping it here is
                // what previously made a detach indistinguishable from a cancelled load.
                Admission.WAIT ->
                    EngineLog.i(TAG, "flush: surface 已脱离，保留 queued source 等待下一次 attach")
                Admission.DISCARD -> {
                    EngineLog.i(TAG, "attachSurface: discarding stale queued source for epoch $epoch (current=${bridge.currentEpoch()})")
                    clearPending()
                    source.close()
                }
                Admission.SUBMIT -> {
                    EngineLog.i(TAG, "attachSurface: surface ready, flushing queued $label (epoch=$epoch)")
                    clearPending()
                    submit(source, startMs, label, epoch = epoch, extraOptions = options)
                }
            }
        }
    }

    /** Caller must hold [surfaceLock]. The source is handed off, not closed. */
    private fun clearPending() {
        pendingSource = null
        pendingOptions = emptyList()
        pendingLabel = ""
        pendingEpoch = 0L
    }

    fun detachSurface(surface: Any?) {
        synchronized(surfaceLock) {
            if (!isSurfaceAttached) return
            if (surface != null && attachedSurfaceRef !== surface) {
                EngineLog.i(TAG, "detachSurface ignored: engine holds a different surface")
                return
            }
            isSurfaceAttached = false
            attachedSurfaceRef = null
            cancelRenderContextWait()
            bridge.detachSurface()
        }
    }

    fun redraw() {
        SwitchTrace.log("REDRAW_REQUESTED", "surfaceAttached=$isSurfaceAttached")
        if (isSurfaceAttached) {
            bridge.redraw()
        }
    }

    fun stop(sendStopCommand: Boolean) {
        bridge.nextEpoch()
        nativeFileLoadedEpoch = -1L
        currentLoadJob?.cancel()
        currentLoadJob = null
        discardPending()
        synchronized(surfaceLock) {
            isBackgroundPlaybackAllowed = false
            requestedTitle = ""
            cancelRenderContextWait()
        }
        detachSurface(null)
        if (sendStopCommand) {
            if (hasExternalHttpHeaders) {
                restoreBaselineHttpHeaders()
            }
            bridge.command(arrayOf("stop"))
        } else {
            activeHttpHeaderFields = null
            hasExternalHttpHeaders = false
        }
    }

    fun release() {
        bridge.nextEpoch()
        nativeFileLoadedEpoch = -1L
        currentLoadJob?.cancel()
        currentLoadJob = null
        discardPending()
        synchronized(surfaceLock) {
            isSurfaceAttached = false
            attachedSurfaceRef = null
            isBackgroundPlaybackAllowed = false
            activeHttpHeaderFields = null
            hasExternalHttpHeaders = false
            requestedTitle = ""
            cancelRenderContextWait()
        }
    }
}
