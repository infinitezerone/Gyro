package dev.gyro.core.domain.session

import android.net.Uri
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.NoOpExternalSubtitleStore
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.domain.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Coordinates single-stream media loading, resume/header resolution, per-file state restoration,
 * companion/external subtitle mounting, and recovery reloads inside `:core:domain`.
 */
internal class MediaLoadOrchestrator(
    private val engine: PlayerEngine,
    private val mediaRepository: MediaRepository,
    private val historyRepository: PlaybackHistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val subtitleRepository: SubtitleRepository,
    private val serviceLauncher: PlaybackServiceLauncher,
    private val saveProgressUseCase: SavePlaybackProgressUseCase,
    private val sessionStateHolder: PlaybackSessionStateHolder,
    private val playlistStateHolder: PlaylistStateHolder,
    private val trackPreferenceHolder: SessionTrackPreferenceHolder,
    private val scope: CoroutineScope,
    private val browseRemoteDirectory: BrowseRemoteDirectoryUseCase? = null,
    private val externalSubtitleStore: ExternalSubtitleStore = NoOpExternalSubtitleStore,
    private val externalSubtitleHolder: SessionExternalSubtitleHolder = SessionExternalSubtitleHolder(),
) {

    fun load(source: PlaybackSource): Job? {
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
            engine.clearAbLoop()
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
            )

            val resolvedTitle = knownTitle ?: mediaRepository.getDisplayName(targetUri)
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            val progress = historyRepository.getProgress(targetUri)
            val savedExternalSubs = progress?.perFileState?.externalSubtitles.orEmpty()
            externalSubtitleHolder.setForUri(targetUri, savedExternalSubs)
            val startPos = startPosOverrideMs?.coerceAtLeast(0L)
                ?: if (settings.autoResume && progress != null && !progress.isCompleted && progress.positionMs >= 2000L) {
                    progress.positionMs
                } else {
                    0L
                }
            val initialDuration = progress?.durationMs?.takeIf { it > 0L }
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

            if (source is PlaybackSource.Single) {
                scope.launch {
                    hydrateSiblingPlaylist(targetUri, isCurrentLoad)
                }
            }

            progress?.perFileState?.takeIf { !it.isDefault }?.let { savedState ->
                if (isCurrentLoad() && awaitLoadSettled(targetUri, isCurrentLoad)) {
                    engine.tuning.setSubtitleDelay(savedState.subtitleDelaySec)
                    engine.tuning.setAudioDelay(savedState.audioDelaySec)
                }
            }

            val savedSubTrackId = progress?.perFileState?.subtitleTrackId
            if ((settings.subAutoLoad || externalSubtitles.isNotEmpty() || savedExternalSubs.isNotEmpty()) && isCurrentLoad()) {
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
                    for (sub in savedExternalSubs) {
                        if (!isCurrentLoad()) break
                        val file = externalSubtitleStore.resolveFile(sub) ?: continue
                        engine.trackManager.addSubtitle(
                            path = file.absolutePath,
                            select = (savedSubTrackId != 0),
                            title = sub.title,
                        )
                    }
                    val orderedSubs = externalSubtitles.filter { !it.select } + externalSubtitles.filter { it.select }
                    for (sub in orderedSubs) {
                        if (!isCurrentLoad()) break
                        mountSubtitle(sub.uri, select = sub.select, title = sub.title)
                    }
                }
            }

            val savedAudioTrackId = progress?.perFileState?.audioTrackId
            val savedSecondarySubTrackId = progress?.perFileState?.secondarySubtitleTrackId?.takeIf { it > 0 }
            val hasTrackPreferences = trackPreferenceHolder.hasPreferences() ||
                listOf(savedAudioTrackId, savedSubTrackId, savedSecondarySubTrackId).any { it != null }
            if (hasTrackPreferences && isCurrentLoad()) {
                if (awaitLoadSettled(targetUri, isCurrentLoad)) {
                    val tracks = engine.state.value.tracks
                    val uriKey = targetUri.toString()
                    val targetAudio = trackPreferenceHolder.resolveTrackId(TrackType.AUDIO, tracks, uriKey)
                        ?: savedAudioTrackId
                    if (targetAudio != null &&
                        targetAudio > 0 &&
                        tracks.any { it.type == TrackType.AUDIO && it.id == targetAudio && !it.isSelected }
                    ) {
                        engine.trackManager.selectTrack(TrackType.AUDIO, targetAudio)
                    }
                    if (externalSubtitles.none { it.select }) {
                        val targetSub = trackPreferenceHolder.resolveTrackId(TrackType.SUBTITLE, tracks, uriKey)
                            ?: savedSubTrackId
                        if (targetSub != null) {
                            if (targetSub <= 0) {
                                if (tracks.any { it.type == TrackType.SUBTITLE && it.isSelected }) {
                                    engine.trackManager.selectTrack(TrackType.SUBTITLE, targetSub)
                                }
                            } else if (tracks.any { it.type == TrackType.SUBTITLE && it.id == targetSub && !it.isSelected }) {
                                engine.trackManager.selectTrack(TrackType.SUBTITLE, targetSub)
                            }
                        }
                    }
                    if (savedSecondarySubTrackId != null) {
                        val currentTracks = engine.state.value.tracks
                        val activePrimarySubId = currentTracks
                            .firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }
                            ?.id
                            ?: 0
                        if (isEligibleSecondarySubtitle(currentTracks, activePrimarySubId, savedSecondarySubTrackId)) {
                            engine.trackManager.selectSecondarySubtitle(savedSecondarySubTrackId)
                        }
                    }
                }
            }
        }
        serviceLauncher.start()
        return job
    }

    private fun isEligibleSecondarySubtitle(
        tracks: List<TrackInfo>,
        primarySubId: Int,
        secondarySubId: Int,
    ): Boolean {
        if (primarySubId <= 0 || secondarySubId == primarySubId) return false
        return tracks.any {
            it.type == TrackType.SUBTITLE &&
                it.id == secondarySubId &&
                it.subtitleKind != SubtitleTrackKind.BITMAP
        }
    }

    private suspend fun awaitLoadSettled(targetUri: Uri, isCurrentLoad: () -> Boolean): Boolean {
        val loadedSnapshot = engine.state.first {
            !isCurrentLoad() ||
                (it.currentUri == targetUri &&
                    (it.session is SessionPhase.Loaded || it.session is SessionPhase.Failed))
        }
        currentCoroutineContext().ensureActive()
        return isCurrentLoad() && loadedSnapshot.session is SessionPhase.Loaded
    }

    fun reloadUriForRecovery(
        uri: Uri,
        resumePosMs: Long,
        title: String?,
        width: Int,
        height: Int,
    ) {
        load(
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
    }

    fun reloadRawTargetForRecovery(rawItem: MediaItem) {
        val reloadTarget = rawItem.uri ?: Uri.parse(rawItem.target)
        sessionStateHolder.launchLoad(uri = reloadTarget, scope = scope) { isCurrent ->
            if (!isCurrent()) return@launchLoad
            engine.load(rawItem)
        }
    }

    private suspend fun hydrateSiblingPlaylist(
        targetUri: Uri,
        isCurrentLoad: () -> Boolean,
    ) {
        val uriStr = targetUri.toString()
        when {
            RemoteUri.isRemoteUri(uriStr) -> {
                val sourceId = RemoteUri.sourceId(uriStr) ?: return
                val type = RemoteUri.type(uriStr) ?: return
                val parentPath = RemoteUri.parentPath(uriStr).orEmpty()
                val browse = browseRemoteDirectory ?: return
                val entries = browse.peek(sourceId, parentPath)
                    ?: runCatching { browse(sourceId, parentPath) }.getOrNull()
                    ?: return
                val folderName = parentPath.substringAfterLast('/')
                val items = entries
                    .filter { it.isPlayableVideo }
                    .map { entry ->
                        VideoMediaItem(
                            id = RemoteUri.stableItemId(sourceId, entry.path),
                            uriString = RemoteUri.build(type, sourceId, entry.path),
                            displayName = entry.displayTitle,
                            durationMs = 0L,
                            sizeBytes = entry.sizeBytes,
                            width = 0,
                            height = 0,
                            dateModified = entry.lastModifiedMs,
                            folderName = folderName,
                            thumbnailUrl = entry.thumbnailUrl,
                        )
                    }
                if (isCurrentLoad() && items.size > 1) {
                    val idx = items.indexOfFirst { it.uriString == uriStr }
                    if (idx >= 0) {
                        playlistStateHolder.setPlaylist(items, idx)
                    }
                }
            }
            uriStr.startsWith("content://", ignoreCase = true) ||
                uriStr.startsWith("file://", ignoreCase = true) -> {
                val allVideos = mediaRepository.observeVideos().value
                    ?: runCatching { mediaRepository.getVideos() }.getOrDefault(emptyList())
                val matched = allVideos.firstOrNull { it.uriString == uriStr } ?: return
                val folderItems = allVideos.filter { it.folderId == matched.folderId }
                if (isCurrentLoad() && folderItems.size > 1) {
                    val idx = folderItems.indexOfFirst { it.uriString == uriStr }
                    if (idx >= 0) {
                        playlistStateHolder.setPlaylist(folderItems, idx)
                    }
                }
            }
        }
    }
}
