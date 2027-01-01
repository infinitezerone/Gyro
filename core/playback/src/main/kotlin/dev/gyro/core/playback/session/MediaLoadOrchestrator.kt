package dev.gyro.core.playback.session

import android.content.ContentResolver
import android.net.Uri
import androidx.core.net.toUri
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.NoOpExternalSubtitleStore
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.playback.model.ExternalSubtitle
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SubtitleFileTypes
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
import java.io.File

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
    private val downloadRepository: DownloadRepository? = null,
) {

    private data class LoadSourceMetadata(
        val knownTitle: String?,
        val width: Int,
        val height: Int,
        val startPosOverrideMs: Long?,
        val httpHeaders: Map<String, String>,
        val externalSubtitles: List<ExternalSubtitle>,
        val preserveHwdecOverride: Boolean,
        val isRecoveryReload: Boolean,
    )

    fun load(source: PlaybackSource): Job? {
        val targetUri = source.uri()
        val currentEngineUri = engine.currentUri.value
        val alreadyActive = sessionStateHolder.isSessionHandlingUri(
            uri = targetUri,
            currentEngineUri = currentEngineUri,
            playbackState = engine.playbackState.value,
        )
        if (source.skipIfAlreadyActive() && alreadyActive) {
            activateAlreadyLoadedSource(source, targetUri)
            return null
        }

        if (currentEngineUri != null && currentEngineUri != targetUri) {
            saveProgressUseCase()
            sessionStateHolder.setResolvedMediaUri(null)
        }

        val metadata = preparePlaylistAndMetadata(source, targetUri)
        val job = sessionStateHolder.launchLoad(uri = targetUri, scope = scope) { isCurrentLoad ->
            executeLoadSequence(source, targetUri, metadata, isCurrentLoad)
        }
        serviceLauncher.start()
        return job
    }

    private fun PlaybackSource.uri(): Uri = when (this) {
        is PlaybackSource.FromPlaylist -> targetItem.contentUri
        is PlaybackSource.Single -> uri
        is PlaybackSource.UriItem -> uri
    }

    private fun PlaybackSource.skipIfAlreadyActive(): Boolean = when (this) {
        is PlaybackSource.FromPlaylist -> false
        is PlaybackSource.Single -> skipIfAlreadyActive
        is PlaybackSource.UriItem -> skipIfAlreadyActive
    }

    private fun PlaybackSource.preferOnline(): Boolean = when (this) {
        is PlaybackSource.FromPlaylist -> preferOnline
        is PlaybackSource.Single -> preferOnline
        is PlaybackSource.UriItem -> preferOnline
    }

    private fun activateAlreadyLoadedSource(source: PlaybackSource, targetUri: Uri) {
        if (source is PlaybackSource.Single) {
            val inPlaylist = playlistStateHolder.items.value.any { it.uriString == targetUri.toString() }
            if (!inPlaylist) {
                val title = source.displayTitle?.takeIf { it.isNotBlank() }
                    ?: engine.state.value.mediaTitle.ifBlank { targetUri.lastPathSegment ?: "Video" }
                playlistStateHolder.setSingle(
                    uriString = targetUri.toString(),
                    displayName = title,
                    thumbnailUrl = source.thumbnailUrl,
                    httpHeaders = source.httpHeaders,
                )
            }
        }
        sessionStateHolder.setSessionActive(true)
        serviceLauncher.start()
    }

    private fun preparePlaylistAndMetadata(source: PlaybackSource, targetUri: Uri): LoadSourceMetadata {
        val preserveHwdecOverride = (source as? PlaybackSource.UriItem)?.preserveHwdecOverride == true
        val isRecoveryReload = (source as? PlaybackSource.UriItem)?.isRecoveryReload == true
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

        val (knownTitle, resolvedWidth, resolvedHeight) = applyPlaylistSelection(source, targetUri)
        return LoadSourceMetadata(
            knownTitle = knownTitle,
            width = resolvedWidth,
            height = resolvedHeight,
            startPosOverrideMs = startPosOverrideMs,
            httpHeaders = httpHeaders,
            externalSubtitles = externalSubtitles,
            preserveHwdecOverride = preserveHwdecOverride,
            isRecoveryReload = isRecoveryReload,
        )
    }

    private fun applyPlaylistSelection(source: PlaybackSource, targetUri: Uri): Triple<String?, Int, Int> =
        when (source) {
            is PlaybackSource.FromPlaylist -> {
                val startIdx = source.playlist
                    .indexOfFirst { it.id == source.targetItem.id || it.uriString == source.targetItem.uriString }
                    .coerceAtLeast(0)
                playlistStateHolder.setPlaylist(source.playlist, startIdx)
                Triple(
                    source.targetItem.displayName.takeIf { it.isNotBlank() },
                    source.targetItem.width,
                    source.targetItem.height,
                )
            }
            is PlaybackSource.Single -> {
                val title = source.displayTitle?.takeIf { it.isNotBlank() }
                playlistStateHolder.setSingle(
                    uriString = targetUri.toString(),
                    displayName = title ?: "",
                    thumbnailUrl = source.thumbnailUrl,
                    httpHeaders = source.httpHeaders,
                )
                Triple(title, 0, 0)
            }
            is PlaybackSource.UriItem -> {
                val matched = playlistStateHolder.items.value.firstOrNull { it.uriString == targetUri.toString() }
                val title = source.displayTitle?.takeIf { it.isNotBlank() }
                    ?: matched?.displayName?.takeIf { it.isNotBlank() }
                val width = if (source.initialWidth > 0) source.initialWidth else (matched?.width ?: 0)
                val height = if (source.initialHeight > 0) source.initialHeight else (matched?.height ?: 0)
                Triple(title, width, height)
            }
        }

    private suspend fun executeLoadSequence(
        source: PlaybackSource,
        targetUri: Uri,
        metadata: LoadSourceMetadata,
        isCurrentLoad: () -> Boolean,
    ) {
        val settings = settingsRepository.settings.first()
        currentCoroutineContext().ensureActive()
        if (!isCurrentLoad()) return

        sessionStateHolder.prepareNewLoad(
            preserveHwdecOverride = metadata.preserveHwdecOverride,
            defaultHwdecMode = settings.defaultHwdecMode,
        )

        val resolvedTitle = resolveLoadTitle(metadata, targetUri)
        currentCoroutineContext().ensureActive()
        if (!isCurrentLoad()) return

        val progress = historyRepository.getProgress(targetUri)
        val savedExternalSubs = progress?.perFileState?.externalSubtitles.orEmpty()
        externalSubtitleHolder.setForUri(targetUri, savedExternalSubs)

        val effectiveHeaders = resolveEffectiveHeaders(source, targetUri, metadata.httpHeaders, progress?.httpHeaders)
        rememberSessionHeadersIfPresent(targetUri, effectiveHeaders)
        currentCoroutineContext().ensureActive()
        if (!isCurrentLoad()) return

        maybeSetSinglePlaylistTitle(source, targetUri, metadata, resolvedTitle)
        val offlineLocalPath = resolveOfflineLocalPath(source, targetUri)
        currentCoroutineContext().ensureActive()
        if (!isCurrentLoad()) return

        sessionStateHolder.setResolvedMediaUri(resolvePlaybackUri(offlineLocalPath, targetUri))

        engine.load(
            buildLoadMediaItem(
                targetUri = targetUri,
                resolvedTitle = resolvedTitle,
                metadata = metadata,
                settingsAutoResume = settings.autoResume,
                progress = progress,
                offlineLocalPath = offlineLocalPath,
                effectiveHeaders = effectiveHeaders,
            )
        )
        maybeHydrateSiblingPlaylist(source, targetUri, isCurrentLoad)

        applySavedDelays(targetUri, progress?.perFileState, isCurrentLoad)
        val savedSubTrackId = progress?.perFileState?.subtitleTrackId
        loadSubtitlesForSession(
            targetUri = targetUri,
            resolvedTitle = resolvedTitle,
            subAutoLoad = settings.subAutoLoad,
            savedExternalSubs = savedExternalSubs,
            externalSubtitles = metadata.externalSubtitles,
            savedSubTrackId = savedSubTrackId,
            isCurrentLoad = isCurrentLoad,
        )
        applySavedTrackPreferences(
            targetUri = targetUri,
            savedState = progress?.perFileState,
            externalSubtitles = metadata.externalSubtitles,
            isCurrentLoad = isCurrentLoad,
        )
    }

    private suspend fun resolveLoadTitle(metadata: LoadSourceMetadata, targetUri: Uri): String? =
        metadata.knownTitle ?: mediaRepository.getDisplayName(targetUri)

    private fun rememberSessionHeadersIfPresent(targetUri: Uri, headers: Map<String, String>) {
        if (headers.isNotEmpty()) {
            sessionStateHolder.rememberSessionHeaders(targetUri.toString(), headers)
        }
    }

    private fun maybeSetSinglePlaylistTitle(
        source: PlaybackSource,
        targetUri: Uri,
        metadata: LoadSourceMetadata,
        resolvedTitle: String?,
    ) {
        if (source is PlaybackSource.Single && metadata.knownTitle == null) {
            playlistStateHolder.setSingle(
                uriString = targetUri.toString(),
                displayName = resolvedTitle ?: targetUri.lastPathSegment ?: "Video",
                thumbnailUrl = source.thumbnailUrl,
                httpHeaders = source.httpHeaders,
            )
        }
    }

    private fun resolvePlaybackUri(offlineLocalPath: String?, targetUri: Uri): Uri =
        offlineLocalPath?.let { Uri.fromFile(File(it)) } ?: targetUri

    private fun buildLoadMediaItem(
        targetUri: Uri,
        resolvedTitle: String?,
        metadata: LoadSourceMetadata,
        settingsAutoResume: Boolean,
        progress: dev.gyro.core.model.PlaybackProgress?,
        offlineLocalPath: String?,
        effectiveHeaders: Map<String, String>,
    ): MediaItem = MediaItem(
        uri = targetUri,
        title = resolvedTitle,
        startPositionMs = resolveStartPosition(metadata.startPosOverrideMs, settingsAutoResume, progress),
        initialDurationMs = resolveInitialDuration(progress, metadata.startPosOverrideMs),
        initialWidth = resolveInitialDimension(metadata.width, progress?.videoWidth),
        initialHeight = resolveInitialDimension(metadata.height, progress?.videoHeight),
        target = offlineLocalPath ?: targetUri.toString(),
        httpHeaders = if (offlineLocalPath != null) emptyMap() else effectiveHeaders,
        isRecoveryReload = metadata.isRecoveryReload,
    )

    private fun resolveInitialDuration(
        progress: dev.gyro.core.model.PlaybackProgress?,
        startPosOverrideMs: Long?,
    ): Long = progress?.durationMs?.takeIf { it > 0L }
        ?: if (startPosOverrideMs != null) engine.state.value.durationMs else 0L

    private fun resolveInitialDimension(metadataValue: Int, progressValue: Int?): Int =
        if (metadataValue > 0) metadataValue else (progressValue ?: 0)

    private fun maybeHydrateSiblingPlaylist(
        source: PlaybackSource,
        targetUri: Uri,
        isCurrentLoad: () -> Boolean,
    ) {
        if (source is PlaybackSource.Single) {
            scope.launch { hydrateSiblingPlaylist(targetUri, isCurrentLoad) }
        }
    }

    private suspend fun resolveOfflineLocalPath(source: PlaybackSource, targetUri: Uri): String? =
        if (source.preferOnline()) {
            null
        } else {
            downloadRepository?.findCompletedLocalPath(targetUri.toString())
        }

    private fun resolveStartPosition(
        startPosOverrideMs: Long?,
        autoResume: Boolean,
        progress: dev.gyro.core.model.PlaybackProgress?,
    ): Long {
        if (startPosOverrideMs != null) return startPosOverrideMs.coerceAtLeast(0L)
        return if (autoResume && progress != null && !progress.isCompleted && progress.positionMs >= 2000L) {
            progress.positionMs
        } else {
            0L
        }
    }

    private fun resolveEffectiveHeaders(
        source: PlaybackSource,
        targetUri: Uri,
        explicitHeaders: Map<String, String>,
        persistedHeaders: Map<String, String>?,
    ): Map<String, String> = when {
        explicitHeaders.isNotEmpty() -> explicitHeaders
        (source as? PlaybackSource.Single)?.httpHeadersExplicit == true -> emptyMap()
        else -> persistedHeaders.orEmpty().ifEmpty { sessionStateHolder.getSessionHeaders(targetUri.toString()) }
    }

    private suspend fun applySavedDelays(
        targetUri: Uri,
        savedState: dev.gyro.core.model.PerFilePlaybackState?,
        isCurrentLoad: () -> Boolean,
    ) {
        val state = savedState?.takeIf { !it.isDefault } ?: return
        if (isCurrentLoad() && awaitLoadSettled(targetUri, isCurrentLoad)) {
            engine.tuning.setSubtitleDelay(state.subtitleDelaySec)
            engine.tuning.setAudioDelay(state.audioDelaySec)
        }
    }

    internal suspend fun loadSubtitlesForSession(
        targetUri: Uri,
        resolvedTitle: String?,
        subAutoLoad: Boolean,
        savedExternalSubs: List<dev.gyro.core.model.PersistedExternalSubtitle>,
        externalSubtitles: List<ExternalSubtitle>,
        savedSubTrackId: Int?,
        isCurrentLoad: () -> Boolean,
    ) {
        val needsSubtitles = subAutoLoad || externalSubtitles.isNotEmpty() || savedExternalSubs.isNotEmpty()
        if (!needsSubtitles || !isCurrentLoad() || !awaitLoadSettled(targetUri, isCurrentLoad)) return

        val mountedPaths = mutableSetOf<String>()
        if (subAutoLoad) {
            mountCompanionSubtitles(targetUri, resolvedTitle, savedSubTrackId, mountedPaths, isCurrentLoad)
        }
        for (sub in savedExternalSubs) {
            if (!isCurrentLoad()) break
            val file = externalSubtitleStore.resolveFile(sub) ?: continue
            if (!mountedPaths.add(file.absolutePath)) continue
            engine.trackManager.addSubtitle(
                path = file.absolutePath,
                select = savedSubTrackId != 0,
                title = sub.title,
            )
        }
        val orderedSubs = externalSubtitles.filter { !it.select } + externalSubtitles.filter { it.select }
        for (sub in orderedSubs) {
            if (!isCurrentLoad()) break
            mountSubtitle(targetUri, sub.uri, select = sub.select, title = sub.title, isCurrentLoad = isCurrentLoad)
        }
    }

    private suspend fun mountCompanionSubtitles(
        targetUri: Uri,
        resolvedTitle: String?,
        savedSubTrackId: Int?,
        mountedPaths: MutableSet<String>,
        isCurrentLoad: () -> Boolean,
    ) {
        val companions = resolveCompanionCandidates(targetUri, resolvedTitle, isCurrentLoad)
        companions.forEachIndexed { index, candidate ->
            if (!isCurrentLoad()) return@forEachIndexed
            val select = index == 0 && savedSubTrackId != 0
            if (candidate.localPath != null) {
                if (mountedPaths.add(candidate.localPath)) {
                    engine.trackManager.addSubtitle(
                        path = candidate.localPath,
                        select = select,
                        title = candidate.title,
                    )
                }
            } else {
                mountSubtitle(
                    targetUri = targetUri,
                    subUri = candidate.sourceUri,
                    select = select,
                    title = candidate.title,
                    isCurrentLoad = isCurrentLoad,
                )
            }
        }
    }

    private data class ResolvedCompanionSubtitle(
        val sourceUri: Uri,
        val localPath: String?,
        val title: String?,
    )

    private suspend fun resolveCompanionCandidates(
        targetUri: Uri,
        resolvedTitle: String?,
        isCurrentLoad: () -> Boolean,
    ): List<ResolvedCompanionSubtitle> {
        val uris = subtitleRepository.findCompanionSubtitles(targetUri, resolvedTitle)
        if (uris.isEmpty()) return emptyList()
        val resolved = uris.mapNotNull { subUri ->
            if (!isCurrentLoad()) return@mapNotNull null
            if (subUri.scheme == ContentResolver.SCHEME_CONTENT) {
                if (externalSubtitleStore !== NoOpExternalSubtitleStore) {
                    val persisted = externalSubtitleStore.importFromUri(subUri)
                    val file = persisted?.let(externalSubtitleStore::resolveFile)
                    if (persisted != null && file != null) {
                        ResolvedCompanionSubtitle(subUri, file.absolutePath, persisted.title)
                    } else {
                        ResolvedCompanionSubtitle(subUri, null, subUri.lastPathSegment)
                    }
                } else {
                    ResolvedCompanionSubtitle(subUri, null, subUri.lastPathSegment)
                }
            } else {
                val localPath = subUri.path?.takeIf { it.isNotBlank() }
                val title = localPath?.let { File(it).name } ?: subUri.lastPathSegment
                ResolvedCompanionSubtitle(subUri, localPath, title)
            }
        }
        val videoName = resolvedTitle?.takeIf { it.isNotBlank() }
            ?: targetUri.lastPathSegment.orEmpty()
        val comparator = SubtitleFileTypes.companionPriorityComparator(
            SubtitleFileTypes.videoBaseName(videoName),
        )
        return resolved.sortedWith { a, b -> comparator.compare(a.title.orEmpty(), b.title.orEmpty()) }
    }

    private suspend fun mountSubtitle(
        targetUri: Uri,
        subUri: Uri,
        select: Boolean,
        title: String?,
        isCurrentLoad: () -> Boolean,
    ) {
        currentCoroutineContext().ensureActive()
        if (!isCurrentLoad()) return
        subtitleRepository.openSubtitle(subUri) { subTarget ->
            if (!isCurrentLoad() || engine.currentUri.value != targetUri) {
                false
            } else {
                engine.trackManager.addSubtitle(path = subTarget, select = select, title = title)
                true
            }
        }
    }

    private suspend fun applySavedTrackPreferences(
        targetUri: Uri,
        savedState: dev.gyro.core.model.PerFilePlaybackState?,
        externalSubtitles: List<ExternalSubtitle>,
        isCurrentLoad: () -> Boolean,
    ) {
        val savedAudioTrackId = savedState?.audioTrackId
        val savedSubTrackId = savedState?.subtitleTrackId
        val savedSecondarySubTrackId = savedState?.secondarySubtitleTrackId?.takeIf { it > 0 }
        val hasTrackPreferences = trackPreferenceHolder.hasPreferences() ||
            listOf(savedAudioTrackId, savedSubTrackId, savedSecondarySubTrackId).any { it != null }
        if (!hasTrackPreferences || !isCurrentLoad() || !awaitLoadSettled(targetUri, isCurrentLoad)) return

        val tracks = engine.state.value.tracks
        val uriKey = targetUri.toString()
        val targetAudio = trackPreferenceHolder.resolveTrackId(TrackType.AUDIO, tracks, uriKey) ?: savedAudioTrackId
        if (shouldSelectPositiveTrack(tracks, TrackType.AUDIO, targetAudio)) {
            engine.trackManager.selectTrack(TrackType.AUDIO, targetAudio!!)
        }
        if (externalSubtitles.none { it.select }) {
            val targetSub = trackPreferenceHolder.resolveTrackId(TrackType.SUBTITLE, tracks, uriKey) ?: savedSubTrackId
            applyPrimarySubtitleSelection(tracks, targetSub)
        }
        if (savedSecondarySubTrackId != null) {
            val currentTracks = engine.state.value.tracks
            val activePrimarySubId = currentTracks.firstOrNull {
                it.type == TrackType.SUBTITLE && it.isSelected
            }?.id ?: 0
            if (isEligibleSecondarySubtitle(currentTracks, activePrimarySubId, savedSecondarySubTrackId)) {
                engine.trackManager.selectSecondarySubtitle(savedSecondarySubTrackId)
            }
        }
    }

    private fun shouldSelectPositiveTrack(tracks: List<TrackInfo>, type: TrackType, trackId: Int?): Boolean {
        if (trackId == null || trackId <= 0) return false
        return tracks.any { it.type == type && it.id == trackId && !it.isSelected }
    }

    private fun applyPrimarySubtitleSelection(tracks: List<TrackInfo>, targetSub: Int?) {
        if (targetSub == null) return
        if (targetSub <= 0) {
            if (tracks.any { it.type == TrackType.SUBTITLE && it.isSelected }) {
                engine.trackManager.selectTrack(TrackType.SUBTITLE, targetSub)
            }
        } else if (shouldSelectPositiveTrack(tracks, TrackType.SUBTITLE, targetSub)) {
            engine.trackManager.selectTrack(TrackType.SUBTITLE, targetSub)
        }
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
                isRecoveryReload = true,
            )
        )
    }

    fun reloadRawTargetForRecovery(rawItem: MediaItem) {
        val reloadTarget = rawItem.uri ?: rawItem.target.toUri()
        val resolvedTarget = if (rawItem.target.startsWith("/")) {
            Uri.fromFile(File(rawItem.target))
        } else {
            rawItem.target.toUri()
        }
        sessionStateHolder.launchLoad(uri = reloadTarget, scope = scope) { isCurrent ->
            if (!isCurrent()) return@launchLoad
            sessionStateHolder.setResolvedMediaUri(resolvedTarget)
            engine.load(rawItem.copy(isRecoveryReload = true))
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
