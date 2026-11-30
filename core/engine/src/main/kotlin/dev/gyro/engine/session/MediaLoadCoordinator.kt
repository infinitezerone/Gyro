package dev.gyro.engine.session

import android.net.Uri
import android.view.Surface
import androidx.core.net.toUri
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.audio.AudioEffectsController
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.core.model.HWDEC_HARDWARE_COPY
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.engine.media.MediaResourceResolver
import dev.gyro.engine.media.ResolvedMediaSource
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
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
) {

    companion object {
        private const val TAG = "MediaLoadCoordinator"

        /**
         * How long a submitted load may make no progress before it is reported as stalled.
         * Must stay well above mpv's `network-timeout` (15 s) so slow sources are not misread.
         */
        internal const val STALL_TIMEOUT_MS = 30_000L

        /** Application-owned remote schemes resolved through [RemoteMediaResolver] before load. */
        private val REMOTE_SCHEMES = listOf("gyrodav://", "gyrosmb://")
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

    @Volatile
    private var currentLoadJob: Job? = null

    @Volatile
    private var hasExternalHttpHeaders: Boolean = false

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
                        submitOrQueue(resolved, item.startPositionMs, target, epoch = jobEpoch)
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
                            ResolvedMediaSource(
                                resolved.targetUrl,
                                perFileOptions = resolved.perFileOptions
                            ),
                            item.startPositionMs,
                            target,
                            epoch = jobEpoch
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
                    }
                }
            }
        } else {
            submitOrQueue(
                ResolvedMediaSource(target),
                item.startPositionMs,
                target,
                epoch = epoch,
            )
        }
    }

    /**
     * The AImageReader zero-copy interop proved unusable (native saw repeated render-buffer
     * failures): pin `hwdec` to `mediacodec-copy` for this engine instance and reload the
     * current file in place. Explicit user configuration wins — the fallback only applies to
     * the auto-resolved default, never to a mode the user picked.
     */
    fun reloadWithSafeHwdec() {
        val userConfigured = configurator.currentState.userOptions.keys
            .any { it.trim().lowercase() == "hwdec" }
        val uri = store.current.currentUri
        if (userConfigured || uri == null) {
            EngineLog.i(TAG, "hwdec fallback skipped (userConfigured=$userConfigured, uri=$uri)")
            return
        }
        val safeMode = HWDEC_HARDWARE_COPY
        EngineLog.w(TAG, "hwdec fallback: pinning hwdec=$safeMode and reloading $uri")
        bridge.setPropertyString("hwdec", safeMode)
        store.update { it.copy(hwdecRequested = safeMode) }
        load(MediaItem(uri = uri, startPositionMs = timeline.timePosMs.value))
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
            store.update { it.copy(playbackState = PlaybackState.BUFFERING) }
            timeline.onLoadStarted(startPositionMs, initialDurationMs)

            requestedTitle = title?.trim().orEmpty()
            val urlTitle = MediaUrlTitleExtractor.extractFromUrl(target)
            val resolvedTitle = requestedTitle.ifBlank {
                urlTitle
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

    private fun submitOrQueue(
        source: ResolvedMediaSource,
        startPositionMs: Long,
        label: String,
        epoch: Long = bridge.currentEpoch()
    ) {
        synchronized(surfaceLock) {
            if (epoch != bridge.currentEpoch()) {
                EngineLog.i(TAG, "submitOrQueue: dropping obsolete load for epoch $epoch (current=${bridge.currentEpoch()})")
                source.close()
                return
            }
            if (!isSurfaceAttached && !isBackgroundPlaybackAllowed) {
                EngineLog.i(TAG, "load: surface not attached yet, queueing $label (epoch=$epoch)")
                discardPending()
                pendingSource = source
                pendingStartMs = startPositionMs
                pendingLabel = label
                pendingEpoch = epoch
                store.batch {
                    store.update {
                        it.copy(
                            playbackState = PlaybackState.BUFFERING,
                            session = SessionPhase.AwaitingSurface(label, startPositionMs)
                        )
                    }
                }
                return
            }
            submit(source, startPositionMs, label, epoch = epoch)
        }
    }

    private fun submit(
        source: ResolvedMediaSource,
        startPositionMs: Long,
        label: String,
        epoch: Long = bridge.currentEpoch()
    ) {
        EngineLog.i(TAG, "submit: ENTER epoch=$epoch, label=$label")
        if (epoch != bridge.currentEpoch()) {
            EngineLog.i(TAG, "submit: dropping obsolete load for epoch $epoch (current=${bridge.currentEpoch()})")
            source.close()
            return
        }
        val target = source.takeTargetUrl()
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
            (source.perFileOptions + demuxerCacheOptions(label)).forEach { (key, value) ->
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
        armStallCheck(epoch)
    }

    /**
     * Bounds a submitted load that produced no signal at all.
     *
     * When mpv's core is wedged (a vendor decoder stuck in `MediaCodec`), neither `FILE_LOADED`
     * nor `END_FILE` ever arrives, so the session would keep spinning forever. This check runs on
     * the engine scope — never on the blocked write path — and reads only the store and timeline,
     * so it still fires when the event pump is dead.
     *
     * A slow source is not a stall: buffer growth, cache throughput or any position movement means
     * data is still flowing, so the window is re-armed instead of failing a stream that is merely
     * buffering. Only the complete absence of movement is terminal.
     */
    private fun armStallCheck(epoch: Long) {
        val startedAtPosition = timeline.timePosMs.value
        val startedAtBuffered = timeline.bufferedPosMs.value
        val startedDiagnostics = store.diagnostics.value
        coroutineScope().launch {
            delay(STALL_TIMEOUT_MS)
            if (epoch != bridge.currentEpoch()) return@launch
            val snapshot = store.current
            val stillWaiting = snapshot.session.isSwitching ||
                snapshot.playbackState == PlaybackState.BUFFERING
            if (!stillWaiting) return@launch
            val diagnostics = store.diagnostics.value
            val dataFlowing = timeline.isFileLoaded ||
                snapshot.firstFrameRendered ||
                timeline.timePosMs.value != startedAtPosition ||
                timeline.bufferedPosMs.value != startedAtBuffered ||
                // Compare against the previous window instead of testing "> 0": a value left over
                // from before the hang must buy at most one extra window, never mask a stall.
                diagnostics.cacheSpeedBytesPerSec != startedDiagnostics.cacheSpeedBytesPerSec ||
                diagnostics.cacheForwardBytes != startedDiagnostics.cacheForwardBytes ||
                diagnostics.cacheDurationSec != startedDiagnostics.cacheDurationSec
            if (dataFlowing) {
                // Slow network or slow buffering: alive, so grant another window.
                armStallCheck(epoch)
                return@launch
            }
            val uri = snapshot.currentUri?.toString().orEmpty()
            val isNetwork = uri.isNotEmpty() && PlaybackProgress.isNetworkStreamUri(uri)
            val error = PlaybackError.PlaybackStalled(
                if (isNetwork) {
                    "Network source delivered no data for ${STALL_TIMEOUT_MS / 1000}s"
                } else {
                    "Playback made no progress for ${STALL_TIMEOUT_MS / 1000}s"
                }
            )
            EngineLog.w(
                TAG,
                "stall check: no progress since epoch $epoch (network=$isNetwork), reporting terminal error",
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
        }
    }

    private fun createNetworkCheck(uri: String): Boolean =
        uri.isNotEmpty() && PlaybackProgress.isNetworkStreamUri(uri)

    fun attachSurface(surface: Surface) {
        synchronized(surfaceLock) {
            attachedSurfaceRef = surface
            isSurfaceAttached = true
            isBackgroundPlaybackAllowed = false
            bridge.attachSurface(surface)
            flushPendingSourceOnSurfaceReady()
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
            flushPendingSourceOnSurfaceReady()
        }
    }

    private fun flushPendingSourceOnSurfaceReady() {
        synchronized(surfaceLock) {
            pendingSource?.let { source ->
                val startMs = pendingStartMs
                val label = pendingLabel
                val epoch = pendingEpoch
                pendingSource = null
                pendingLabel = ""
                pendingEpoch = 0L
                if (epoch == bridge.currentEpoch()) {
                    EngineLog.i(TAG, "attachSurface: surface ready, flushing queued $label (epoch=$epoch)")
                    submit(source, startMs, label, epoch = epoch)
                } else {
                    EngineLog.i(TAG, "attachSurface: discarding stale queued source for epoch $epoch (current=${bridge.currentEpoch()})")
                    source.close()
                }
            }
        }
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
        currentLoadJob?.cancel()
        currentLoadJob = null
        discardPending()
        synchronized(surfaceLock) {
            isBackgroundPlaybackAllowed = false
            requestedTitle = ""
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
        currentLoadJob?.cancel()
        discardPending()
    }
}
