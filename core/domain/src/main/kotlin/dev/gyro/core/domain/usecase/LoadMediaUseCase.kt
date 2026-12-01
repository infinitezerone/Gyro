package dev.gyro.core.domain.usecase

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.session.PlaybackSessionStateHolder
import dev.gyro.core.domain.session.PlaylistStateHolder
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.SessionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Single-method UseCase orchestrating media loading across all [PlaybackSource] variants:
 * 1. Checkpoints current progress and resets transient viewport zoom/pan on track change.
 * 2. Updates `:core:domain` [PlaylistStateHolder] queue atomically when requested (`FromPlaylist` / `Single`).
 * 3. Deduplicates already-active or in-flight playback when `skipIfAlreadyActive` is enabled.
 * 4. Cancels any superseded in-flight load and guards async steps with a monotonic generation token.
 * 5. Resolves missing titles, auto-resume positions, hwdec override restoration, and companion
 *    subtitles via main-safe repositories without performing manual dispatcher switching.
 * 6. Keeps the session monitor and background playback service active.
 */
class LoadMediaUseCase @Inject constructor(
    private val engine: PlayerEngine,
    private val mediaRepository: MediaRepository,
    private val historyRepository: PlaybackHistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val subtitleRepository: SubtitleRepository,
    private val serviceLauncher: PlaybackServiceLauncher,
    private val sessionStateHolder: PlaybackSessionStateHolder,
    private val playlistStateHolder: PlaylistStateHolder,
    private val saveProgressUseCase: SavePlaybackProgressUseCase,
    @ApplicationScope private val scope: CoroutineScope,
) {
    operator fun invoke(source: PlaybackSource): Job? {
        val targetUri = when (source) {
            is PlaybackSource.FromPlaylist -> source.targetItem.contentUri
            is PlaybackSource.Single -> source.uri
            is PlaybackSource.UriItem -> source.uri
        }

        val skipIfAlreadyActive = when (source) {
            is PlaybackSource.FromPlaylist -> false
            is PlaybackSource.Single -> source.skipIfAlreadyActive
            is PlaybackSource.UriItem -> source.skipIfAlreadyActive
        }

        val currentEngineUri = engine.currentUri.value
        val state = engine.playbackState.value
        val alreadyActive = sessionStateHolder.isSessionHandlingUri(
            uri = targetUri,
            currentEngineUri = currentEngineUri,
            playbackState = state,
        )

        if (skipIfAlreadyActive && alreadyActive) {
            if (source is PlaybackSource.Single) {
                val existingItems = playlistStateHolder.items.value
                val inPlaylist = existingItems.any { it.uriString == targetUri.toString() }
                if (!inPlaylist) {
                    val title = source.displayTitle?.takeIf { it.isNotBlank() }
                        ?: engine.state.value.mediaTitle.ifBlank { targetUri.lastPathSegment ?: "Video" }
                    playlistStateHolder.setSingle(targetUri, title)
                }
            }
            sessionStateHolder.setSessionActive(true)
            ensureSessionMonitorActive()
            serviceLauncher.start()
            return null
        }

        if (currentEngineUri != null && currentEngineUri != targetUri) {
            saveProgressUseCase()
        }

        val preserveHwdecOverride = (source as? PlaybackSource.UriItem)?.preserveHwdecOverride == true
        val startPosOverrideMs = when (source) {
            is PlaybackSource.FromPlaylist -> source.startPositionOverrideMs
            is PlaybackSource.Single -> source.startPositionOverrideMs
            is PlaybackSource.UriItem -> source.startPositionOverrideMs
        }
        val httpHeaders = when (source) {
            is PlaybackSource.FromPlaylist -> source.httpHeaders
            is PlaybackSource.Single -> source.httpHeaders
            is PlaybackSource.UriItem -> source.httpHeaders
        }
        // Session-scoped memory of the headers each URI was opened with. Reloads (hwdec fallback,
        // retry) come back as UriItem without headers, so without this the second request loses
        // Authorization/Referer and surfaces as a decode error. Deliberately not persisted.
        if (httpHeaders.isNotEmpty()) {
            sessionStateHolder.rememberSessionHeaders(targetUri.toString(), httpHeaders)
        }
        val externalSubtitles = when (source) {
            is PlaybackSource.FromPlaylist -> source.externalSubtitles
            is PlaybackSource.Single -> source.externalSubtitles
            is PlaybackSource.UriItem -> emptyList()
        }
        if (!preserveHwdecOverride) {
            engine.geometry.resetZoomAndPan()
        }

        val knownTitle: String?
        val resolvedWidth: Int
        val resolvedHeight: Int

        when (source) {
            is PlaybackSource.FromPlaylist -> {
                val startIdx = source.playlist
                    .indexOfFirst { it.id == source.targetItem.id || it.uriString == source.targetItem.uriString }
                    .coerceAtLeast(0)
                playlistStateHolder.setPlaylist(source.playlist, startIdx)
                knownTitle = source.targetItem.displayName.takeIf { it.isNotBlank() }
                resolvedWidth = source.targetItem.width
                resolvedHeight = source.targetItem.height
            }
            is PlaybackSource.Single -> {
                knownTitle = source.displayTitle?.takeIf { it.isNotBlank() }
                playlistStateHolder.setSingle(targetUri, knownTitle ?: "")
                resolvedWidth = 0
                resolvedHeight = 0
            }
            is PlaybackSource.UriItem -> {
                val matched = playlistStateHolder.items.value.firstOrNull { it.uriString == targetUri.toString() }
                knownTitle = source.displayTitle?.takeIf { it.isNotBlank() }
                    ?: matched?.displayName?.takeIf { it.isNotBlank() }
                resolvedWidth = if (source.initialWidth > 0) source.initialWidth else (matched?.width ?: 0)
                resolvedHeight = if (source.initialHeight > 0) source.initialHeight else (matched?.height ?: 0)
            }
        }

        ensureSessionMonitorActive()
        val job = sessionStateHolder.launchLoad(
            uri = targetUri,
            scope = scope,
        ) { isCurrentLoad ->
            val settings = settingsRepository.settings.first()
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            sessionStateHolder.prepareNewLoad(
                preserveHwdecOverride = preserveHwdecOverride,
                defaultHwdecMode = settings.defaultHwdecMode,
                setEngineHwdec = engine::setHwdec,
            )

            val resolvedTitle = knownTitle ?: mediaRepository.getDisplayName(targetUri)
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            val progress = if (startPosOverrideMs != null) {
                null
            } else {
                historyRepository.getProgress(targetUri)
            }
            val startPos = startPosOverrideMs?.coerceAtLeast(0L)
                ?: if (settings.autoResume && progress != null && !progress.isCompleted && progress.positionMs >= 2000L) {
                    progress.positionMs
                } else {
                    0L
                }
            val initialDuration = progress?.durationMs
                ?: if (startPosOverrideMs != null) engine.state.value.durationMs else 0L
            val effectiveWidth = if (resolvedWidth > 0) resolvedWidth else (progress?.videoWidth ?: 0)
            val effectiveHeight = if (resolvedHeight > 0) resolvedHeight else (progress?.videoHeight ?: 0)
            val effectiveHeaders = when {
                httpHeaders.isNotEmpty() -> httpHeaders
                (source as? PlaybackSource.Single)?.httpHeadersExplicit == true -> emptyMap()
                else -> progress?.httpHeaders.orEmpty()
                    .ifEmpty { sessionStateHolder.getSessionHeaders(targetUri.toString()) }
            }
            if (effectiveHeaders.isNotEmpty()) {
                sessionStateHolder.rememberSessionHeaders(targetUri.toString(), effectiveHeaders)
            }
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            if (source is PlaybackSource.Single && knownTitle == null) {
                playlistStateHolder.setSingle(targetUri, resolvedTitle ?: targetUri.lastPathSegment ?: "Video")
            }
            engine.load(
                uri = targetUri,
                startPositionMs = startPos,
                displayTitle = resolvedTitle,
                initialDurationMs = initialDuration,
                initialWidth = effectiveWidth,
                initialHeight = effectiveHeight,
                httpHeaders = effectiveHeaders,
            )

            // Restore this file's own A/V sync, speed and A-B loop state once mpv actually has the
            // file: these runtime properties are engine-wide, so setting them earlier would race
            // the async load path instead of landing on this file.
            progress?.perFileState?.takeIf { !it.isDefault }?.let { savedState ->
                if (isCurrentLoad() && awaitLoadSettled(targetUri, isCurrentLoad)) {
                    engine.tuning.setSubtitleDelay(savedState.subtitleDelaySec)
                    engine.tuning.setAudioDelay(savedState.audioDelaySec)
                    if (savedState.speed != 1.0f) engine.setSpeed(savedState.speed)
                    if (savedState.abLoopASeconds >= 0.0) engine.setAbLoopA(savedState.abLoopASeconds)
                    if (savedState.abLoopBSeconds >= 0.0) engine.setAbLoopB(savedState.abLoopBSeconds)
                }
            }

            if ((settings.subAutoLoad || externalSubtitles.isNotEmpty()) && isCurrentLoad()) {
                if (awaitLoadSettled(targetUri, isCurrentLoad)) {
                    suspend fun mountSubtitle(subUri: Uri, select: Boolean, title: String?) {
                        currentCoroutineContext().ensureActive()
                        if (!isCurrentLoad()) return
                        subtitleRepository.openSubtitle(subUri) { subTarget ->
                            if (!isCurrentLoad() || engine.currentUri.value != targetUri) {
                                false
                            } else {
                                engine.trackManager.addSubtitle(
                                    path = subTarget,
                                    select = select,
                                    title = title,
                                )
                                true
                            }
                        }
                    }

                    if (settings.subAutoLoad) {
                        val subUris = subtitleRepository.findCompanionSubtitles(targetUri, resolvedTitle)
                        for (subUri in subUris) {
                            if (!isCurrentLoad()) break
                            mountSubtitle(subUri, select = true, title = null)
                        }
                    }
                    // Mount non-selected external subtitles first and selected ones last so
                    // caller-specified `subs.enable` takes precedence.
                    val orderedSubs = externalSubtitles.filter { !it.select } + externalSubtitles.filter { it.select }
                    for (sub in orderedSubs) {
                        if (!isCurrentLoad()) break
                        mountSubtitle(sub.uri, select = sub.select, title = sub.title)
                    }
                }
            }
        }
        serviceLauncher.start()
        return job
    }

    /**
     * Suspends until mpv settles the load of [targetUri] (file loaded, failed, or superseded by a
     * newer load). Returns true only when the file is actually loaded and still the current one.
     */
    private suspend fun awaitLoadSettled(targetUri: Uri, isCurrentLoad: () -> Boolean): Boolean {
        val loadedSnapshot = engine.state.first {
            !isCurrentLoad() ||
                (it.currentUri == targetUri &&
                    (it.session is SessionPhase.Loaded || it.session is SessionPhase.Failed))
        }
        currentCoroutineContext().ensureActive()
        return isCurrentLoad() && loadedSnapshot.session is SessionPhase.Loaded
    }

    internal fun ensureSessionMonitorActive() {
        sessionStateHolder.ensureSessionMonitor(
            scope = scope,
            engine = engine,
            playlist = playlistStateHolder,
            defaultHwdecFlow = settingsRepository.settings.map { it.defaultHwdecMode }.distinctUntilChanged(),
            onSaveProgress = { saveProgressUseCase() },
            onAutoAdvanceNext = {
                val next = playlistStateHolder.autoAdvance() ?: return@ensureSessionMonitor
                invoke(
                    PlaybackSource.UriItem(
                        uri = next.contentUri,
                        displayTitle = next.displayName,
                        initialWidth = next.width,
                        initialHeight = next.height,
                    )
                )
            },
            onReloadUri = { uri, resumePosMs, title, width, height ->
                invoke(
                    PlaybackSource.UriItem(
                        uri = uri,
                        displayTitle = title,
                        initialWidth = width,
                        initialHeight = height,
                        skipIfAlreadyActive = false,
                        startPositionOverrideMs = resumePosMs,
                        preserveHwdecOverride = true,
                    )
                )
            },
            onReloadRawTarget = { rawItem ->
                // Route through the same generation guard as a normal load: a reload must not
                // outlive the session that asked for it, otherwise a late reload restarts playback
                // after the user has already exited or opened something else.
                val reloadTarget = rawItem.uri ?: Uri.parse(rawItem.target)
                sessionStateHolder.launchLoad(uri = reloadTarget, scope = scope) { isCurrent ->
                    if (!isCurrent()) return@launchLoad
                    engine.load(rawItem)
                }
            },
            onEnsureServiceRunning = {
                serviceLauncher.start()
            },
        )
    }
}
