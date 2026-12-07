package dev.gyro.engine.session

import android.net.Uri
import android.view.Surface
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.audio.AudioEffectsController
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.engine.media.MediaResourceResolver
import dev.gyro.engine.media.ResolvedMediaSource
import dev.gyro.engine.media.resolveVideoMimeType
import dev.gyro.engine.config.DecoderResolver
import dev.gyro.engine.config.HwdecDecision
import dev.gyro.engine.model.NoProgressCause
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.TrackType
import dev.gyro.engine.model.toFact
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.trace.EngineLog
import dev.gyro.engine.trace.SwitchTrace
import dev.gyro.engine.tuning.SyncTuningController
import dev.gyro.engine.video.VideoGeometryCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Publishes observations to the session layer; the engine never acts on them itself. */
    private val emitFact: (PlaybackFact) -> Unit = {},
) {

    companion object {
        private const val TAG = "MediaLoadCoordinator"

        /**
         * How long a network load may make no progress before it is reported as stalled.
         *
         * Measured, not guessed: with `network-timeout=15`, a server that accepts and never answers
         * is aborted by mpv itself at 24–29 s, and a 1-byte-per-2s trickle at ~31 s. The window has
         * to sit clearly above both, or this watchdog wins the race and reports a network problem as
         * a dead core — which now means killing the process.
         */
        internal const val STALL_TIMEOUT_MS = 40_000L

        /**
         * The same bound for a local source. There is no network to wait for: a local file either
         * opens in milliseconds or the native core is wedged, so sitting on a spinner for 30 s only
         * delays the verdict.
         */
        internal const val LOCAL_STALL_TIMEOUT_MS = 10_000L

        /**
         * How long an already-loaded file may keep the video clock frozen without presenting a
         * single frame before it is treated as a decoder failure. First frames land in 0.2–0.6 s
         * on healthy hardware, so this is generous while still being an order of magnitude faster
         * than the generic stall bound.
         */
        internal const val NO_PICTURE_TIMEOUT_MS = 6_000L

        /**
         * The same bound for a network source, where joining a live playlist or waiting for the
         * first segment can legitimately hold the picture back for several seconds.
         */
        internal const val NETWORK_NO_PICTURE_TIMEOUT_MS = 15_000L

        /** Progress is sampled at this cadence; it also rounds the timeouts above. */
        private const val PROGRESS_POLL_MS = 500L

        /** Bound on the liveness probe used to tell a stalled source apart from a wedged core. */
        internal const val LIVENESS_PROBE_TIMEOUT_MS = 6_000L

        /**
         * How long a load is still watched while the user keeps it paused. A paused player
         * advances nothing by design, and nothing here should outlive the user's intent: past
         * this point the watch ends and any later failure is mpv's own to report.
         */
        private const val PAUSED_WATCH_LIMIT_MS = 60_000L

        /** Application-owned remote schemes resolved through [RemoteMediaResolver] before load. */
        private val REMOTE_SCHEMES = listOf("gyrodav://", "gyrosmb://", "gyroopenlist://")

        /** context 就绪事件丢失时的兜底：宁可退回旧行为，也不能让队列永久挂起。 */
        private const val RENDER_CONTEXT_TIMEOUT_MS = 600L
    }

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
    /** 已 attach 但 mpv_render_context 尚未就绪：loadfile 必须挂起到 RENDER_BACKEND 事件。 */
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
        val extraOptions = decoder.toPerFileOptions()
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
            epoch = epoch
        )

        currentLoadJob?.cancel()
        discardPending()

        if (effectiveUri?.scheme == "content" || target.startsWith("content://")) {
            val resolvedItem = if (item.uri == null && effectiveUri != null) {
                item.copy(uri = effectiveUri)
            } else {
                item
            }
            val jobEpoch = epoch
            currentLoadJob = coroutineScope().launch {
                var owned: ResolvedMediaSource? = null
                try {
                    val resolved = resolver.resolve(resolvedItem)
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
                    if (jobEpoch == bridge.currentEpoch()) {
                        EngineLog.e(TAG, "load: cannot resolve $target", t)
                        val error = PlaybackErrorClassifier.fromSourceOpenFailure(t)
                        store.update {
                            it.copy(
                                session = SessionPhase.Failed(target, error),
                                error = error,
                                playbackState = PlaybackState.ERROR
                            )
                        }
                        emitFact(error.toFact(""))
                    }
                } finally {
                    owned?.close()
                }
            }
        } else if (remoteResolver != null && REMOTE_SCHEMES.any { target.startsWith(it, ignoreCase = true) }) {
            // Application-owned remote source (WebDAV/SMB): resolve credentials and the concrete
            // transport URL through the injected resolver before handing anything to mpv, so
            // credentials never appear in engine-visible URIs, history, or logs.
            val jobEpoch = epoch
            currentLoadJob = coroutineScope().launch {
                try {
                    val resolved = remoteResolver.resolve(target)
                    SwitchTrace.log(
                        "RESOLVE_REMOTE_DONE",
                        "scheme=${target.substringBefore("://")}, epoch=$jobEpoch"
                    )
                    if (jobEpoch == bridge.currentEpoch()) {
                        submitOrQueue(
                            source = ResolvedMediaSource(
                                resolved.targetUrl,
                                perFileOptions = resolved.perFileOptions
                            ),
                            startPositionMs = item.startPositionMs,
                            label = target,
                            epoch = jobEpoch,
                            extraOptions = extraOptions,
                        )
                    } else {
                        EngineLog.i(
                            TAG,
                            "load: resolved remote target for expired epoch $jobEpoch (current=${bridge.currentEpoch()}), discarding"
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    if (jobEpoch == bridge.currentEpoch()) {
                        EngineLog.e(TAG, "load: cannot resolve remote $target", t)
                        val error = PlaybackErrorClassifier.fromSourceOpenFailure(t)
                        store.update {
                            it.copy(
                                session = SessionPhase.Failed(target, error),
                                error = error,
                                playbackState = PlaybackState.ERROR
                            )
                        }
                        emitFact(error.toFact(""))
                    }
                }
            }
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
        val allocation = DemuxerCacheEvaluator.evaluate(target, context)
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
        hasExternalHttpHeaders = true
    }

    private fun restoreBaselineHttpHeaders() {
        val baseline = configurator.resolveEffectiveOptions()
        bridge.setPropertyString(MpvOption.USER_AGENT.key, baseline[MpvOption.USER_AGENT.key].orEmpty())
        bridge.setPropertyString("referrer", baseline["referrer"].orEmpty())
        bridge.setPropertyString("http-header-fields", baseline["http-header-fields"].orEmpty())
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
        epoch: Long = bridge.currentEpoch()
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
            audio.reset()
            tuning.reset()
            store.updateDiagnostics {
                it.copy(
                    cacheSpeedBytesPerSec = 0L,
                    cacheBufferingPercent = 0,
                )
            }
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
        watchLoadProgress(epoch, label)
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

    /**
     * Watches a submitted load and terminates it when it stops making observable progress.
     *
     * Two different failures look identical on screen (a spinner), but they need different
     * verdicts and different timeouts:
     *
     * - **No signal at all.** A wedged native core (a vendor decoder stuck inside `MediaCodec`)
     *   never delivers `FILE_LOADED`, so nothing upstream notices. This watcher runs on the engine
     *   scope — never on the blocked write path — and reads only the store and timeline, so it
     *   still fires when the event pump is dead.
     * - **Loaded, but no picture.** The file opened and the event pump is alive, yet no frame is
     *   ever presented — mpv may well keep decoding audio and advancing its clock while its video
     *   output stays silent, so position movement is not evidence of health here. This is reported
     *   as [PlaybackError.NoProgress] with [NoProgressCause.NO_PICTURE]: not a stall (the core is
     *   answering), and not a verdict either — the session layer decides whether that earns a
     *   cheaper decoder.
     *
     * A slow source is not a stall: buffer growth, cache throughput or any position movement means
     * data is still flowing. Only the absence of all movement is terminal.
     *
     * `isFileLoaded` used to be one of the "alive" signals. It is a state, not progress, and it
     * hid exactly the second failure mode above: a loaded file with a frozen clock re-armed the
     * window forever and the session spun indefinitely.
     */
    private fun watchLoadProgress(epoch: Long, label: String) {
        // The submitted label, not `currentUri`: a String load keeps no Uri, and network sources
        // need the longer window that mpv's own `network-timeout` implies. LAN sources count as
        // network too — opening a file from a NAS is exactly as slow as streaming it.
        val isNetwork = createNetworkCheck(label) ||
            REMOTE_SCHEMES.any { label.startsWith(it, ignoreCase = true) }
        val noSignalTimeout = if (isNetwork) STALL_TIMEOUT_MS else LOCAL_STALL_TIMEOUT_MS
        val noPictureTimeout = if (isNetwork) NETWORK_NO_PICTURE_TIMEOUT_MS else NO_PICTURE_TIMEOUT_MS
        coroutineScope().launch {
            var lastPosition = timeline.timePosMs.value
            var lastBuffered = timeline.bufferedPosMs.value
            var lastDiagnostics = store.diagnostics.value
            var idleMs = 0L
            var noPictureMs = 0L
            var pausedMs = 0L
            while (true) {
                delay(PROGRESS_POLL_MS)
                if (epoch != bridge.currentEpoch()) return@launch
                val snapshot = store.current
                if (!isAwaitingPlayback(snapshot)) return@launch

                val diagnostics = store.diagnostics.value
                val position = timeline.timePosMs.value
                val buffered = timeline.bufferedPosMs.value
                val clockMoved = position != lastPosition
                val cacheMoved = buffered != lastBuffered ||
                    diagnostics.cacheSpeedBytesPerSec != lastDiagnostics.cacheSpeedBytesPerSec ||
                    diagnostics.cacheForwardBytes != lastDiagnostics.cacheForwardBytes ||
                    diagnostics.cacheDurationSec != lastDiagnostics.cacheDurationSec
                val moved = clockMoved || cacheMoved
                lastPosition = position
                lastBuffered = buffered
                lastDiagnostics = diagnostics

                // A paused file advances nothing by design; time spent paused never counts toward
                // a deadline, so resuming always grants a full window. The watch itself does not
                // run forever on a player the user parked on purpose.
                if (snapshot.playbackState == PlaybackState.READY && !snapshot.isPlaying) {
                    idleMs = 0L
                    noPictureMs = 0L
                    pausedMs += PROGRESS_POLL_MS
                    if (pausedMs >= PAUSED_WATCH_LIMIT_MS) {
                        EngineLog.i(TAG, "progress watch: giving up on a paused load (epoch=$epoch)")
                        return@launch
                    }
                    continue
                }
                pausedMs = 0L

                // 渲染后端创建失败时，"文件已加载但没有首帧"是必然结果，不是解码/网络故障。
                // 在这里判超时只会在后端失败卡片下面再叠一张误归因的播放错误卡，所以整段看门狗
                // 停摆：后端失败本身由独立卡片解释，恢复后首帧到达会把状态自然带回 READY。
                // 读的是 native 已写入的原子快照，不会阻塞，也不属于 mpv 同步读。
                if (bridge.getRenderBackendFailure() != 0) {
                    idleMs = 0L
                    noPictureMs = 0L
                    continue
                }

                idleMs = if (moved || snapshot.firstFrameRendered) 0L else idleMs + PROGRESS_POLL_MS
                // Require a visible surface, a non-audio-only track list, and—for network streams—
                // no active pre-frame buffering. Audio-only files, headless background playback, and
                // slow network buffering must never trigger a decoder downgrade.
                val hasVideoOrUnknown = snapshot.tracks.isEmpty() ||
                    snapshot.tracks.any { it.type == TrackType.VIDEO }
                val loadedButBlind = timeline.isFileLoaded &&
                    !snapshot.firstFrameRendered &&
                    isSurfaceAttached &&
                    hasVideoOrUnknown
                noPictureMs = when {
                    !loadedButBlind -> 0L
                    isNetwork && cacheMoved && !clockMoved -> 0L
                    else -> noPictureMs + PROGRESS_POLL_MS
                }
                val error = evaluateLoadTimeoutError(
                    epoch = epoch,
                    snapshot = snapshot,
                    noPictureMs = noPictureMs,
                    idleMs = idleMs,
                    noPictureTimeout = noPictureTimeout,
                    noSignalTimeout = noSignalTimeout,
                ) ?: continue

                EngineLog.w(
                    TAG,
                    "progress watch: '${error.message}' since epoch $epoch " +
                        "(loaded=${timeline.isFileLoaded}, firstFrame=${snapshot.firstFrameRendered})",
                )
                store.batch {
                    store.update {
                        it.copy(
                            session = SessionPhase.Failed(it.currentUri?.toString(), error),
                            error = error,
                            playbackState = PlaybackState.ERROR,
                        )
                    }
                }
                emitFact(error.toFact(error.hwdecInUse))
                return@launch
            }
        }
    }

    private suspend fun evaluateLoadTimeoutError(
        epoch: Long,
        snapshot: PlaybackSnapshot,
        noPictureMs: Long,
        idleMs: Long,
        noPictureTimeout: Long,
        noSignalTimeout: Long,
    ): PlaybackError.NoProgress? {
        val timedOutNoPicture = noPictureMs > noPictureTimeout
        val timedOutNoSignal = idleMs > noSignalTimeout
        if (!timedOutNoPicture && !timedOutNoSignal) return null

        val waitedMs = if (timedOutNoPicture) noPictureTimeout else noSignalTimeout
        val coreAlive = withContext(ioDispatcher) {
            bridge.probeCoreResponsive(LIVENESS_PROBE_TIMEOUT_MS)
        }
        if (epoch != bridge.currentEpoch()) return null

        val hwdecInUse = snapshot.effectiveDecoderLabel()
        return when {
            !coreAlive -> {
                val fileLoaded = timeline.isFileLoaded || nativeFileLoadedEpoch == epoch
                PlaybackError.NoProgress(
                    trigger = NoProgressCause.CORE_UNRESPONSIVE,
                    waitedMs = waitedMs,
                    hwdecInUse = hwdecInUse,
                    wedgedUnderHardware = fileLoaded &&
                        HwdecMode.fromRuntimeValue(hwdecInUse)?.isHardware == true,
                )
            }
            timedOutNoPicture -> PlaybackError.NoProgress(
                trigger = NoProgressCause.NO_PICTURE,
                waitedMs = waitedMs,
                hwdecInUse = hwdecInUse,
            )
            else -> {
                // Core is alive; abort the stalled load so it stops spinning in the background.
                bridge.commandIfEpoch(epoch, arrayOf("stop"))
                PlaybackError.NoProgress(
                    trigger = NoProgressCause.NO_DATA,
                    waitedMs = waitedMs,
                    hwdecInUse = hwdecInUse,
                )
            }
        }
    }

    /**
     * True while the load is still expected to produce a first picture.
     *
     * Once a frame has been presented the session is considered live: mid-playback freezes are
     * mpv's to report (`end-file`), and this watcher would otherwise have to model buffering.
     */
    private fun isAwaitingPlayback(snapshot: PlaybackSnapshot): Boolean = when (snapshot.playbackState) {
        PlaybackState.IDLE, PlaybackState.ENDED, PlaybackState.ERROR -> false
        PlaybackState.BUFFERING -> true
        PlaybackState.READY -> !snapshot.firstFrameRendered
    }

    private fun createNetworkCheck(uri: String): Boolean =
        uri.isNotEmpty() && PlaybackProgress.isNetworkStreamUri(uri)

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
     * 放行排队中的加载，但只在 `mpv_render_context` 真正建成之后。
     *
     * `attachSurface` 只是把命令投递到渲染线程：`gpu-next` 建 context 要 20+ms，这段时间里 vo
     * 还不可用，直接下发 loadfile 会让 vo 初始化失败，再由 rearm 重来一次——那一次重来就是
     * 进入播放页看到的那下黑。就绪信号来自 native 的 `RENDER_BACKEND` 事件（成功与失败都会发），
     * 失败时同样放行，让 mpv 把真实错误报给 UI。超时兜底只为防止信号丢失导致队列永久挂起。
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
     * 取消等待并复位状态。等待只属于一次 surface attachment：surface 脱离、stop 或 release 时
     * 必须清掉，否则超时兜底或迟到的 RENDER_BACKEND 会在没有 vo 的情况下放行 queued source。
     * 调用方必须已持有 [surfaceLock]。
     */
    private fun cancelRenderContextWait() {
        awaitingRenderContext = false
        renderContextTimeoutJob?.cancel()
        renderContextTimeoutJob = null
    }

    /** native 的 `RENDER_BACKEND` 事件到达：context 已建好（或已失败），放行排队中的加载。 */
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
            hasExternalHttpHeaders = false
            requestedTitle = ""
            cancelRenderContextWait()
        }
    }
}
