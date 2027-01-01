package dev.gyro.feature.player

import android.net.Uri
import dev.gyro.core.aisubtitle.AiSubtitleSessionController
import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleOverlaySettings
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.UserSettings
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordinates player-scoped AI live subtitle syncing, subtitle track translation, and SRT export.
 *
 * The underlying inference/session engine lives in [AiSubtitleSessionController] (`:core:aisubtitle`);
 * this coordinator adapts PlayerViewModel's playback flows and lifecycle to that engine.
 */
internal class PlayerAiSubtitleCoordinator(
    private val session: PlaybackSession,
    private val settingsRepository: SettingsRepository,
    private val settings: StateFlow<UserSettings>,
    private val aiSubtitleController: AiSubtitleSessionController?,
    private val aiSubtitlesEnabled: Boolean,
    private val mediaTitleProvider: () -> String?,
    private val scope: CoroutineScope,
    private val owner: Any,
) {
    val state: StateFlow<AiSubtitleSessionState> =
        aiSubtitleController?.state ?: MutableStateFlow(AiSubtitleSessionState.Idle)

    val textTranslationState: StateFlow<TextSubtitleTranslationState> =
        aiSubtitleController?.textTranslationState ?: MutableStateFlow(TextSubtitleTranslationState.Idle)

    val modelVersion: StateFlow<Int> =
        aiSubtitleController?.let { controller ->
            combine(
                controller.modelStates,
                controller.translationModelStates,
                controller.sileroVadInstalled,
            ) { asr, tr, vadInstalled ->
                (asr.hashCode() * 31 + tr.hashCode()) * 31 + vadInstalled.hashCode()
            }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)
        } ?: MutableStateFlow(0)

    fun startSync() {
        val controller = aiSubtitleController?.takeIf { aiSubtitlesEnabled } ?: return
        scope.launch {
            session.currentUri
                .drop(1)
                .collect {
                    controller.cancelTextSubtitleTranslation()
                }
        }
        @OptIn(ExperimentalCoroutinesApi::class)
        scope.launch {
            val playbackGate = AiSubtitlePlaybackGate()
            var lastDispatchedActive = false
            settings
                .map { it.aiSubtitle }
                .distinctUntilChanged()
                .flatMapLatest { aiSettings ->
                    // Avoid collecting high-frequency timePosMs when AI subtitles are disabled.
                    if (!aiSettings.enabled) {
                        combine(
                            session.currentUri,
                            session.state.map { snapshot ->
                                AiSubtitleIdleState(
                                    mediaTitle = snapshot.mediaTitle,
                                    audioTrackIndex = snapshot.tracks.firstOrNull {
                                        it.type == TrackType.AUDIO && it.isSelected
                                    }?.id,
                                    hasTracks = snapshot.tracks.isNotEmpty(),
                                    playbackState = snapshot.playbackState,
                                )
                            }.distinctUntilChanged(),
                        ) { uri, idle ->
                            AiSubtitleSyncInput(
                                mediaUri = uri?.toString(),
                                mediaTitle = idle.mediaTitle,
                                audioTrackIndex = idle.audioTrackIndex,
                                hasTracks = idle.hasTracks,
                                positionMs = session.timePosMs.value,
                                playbackState = idle.playbackState,
                                settings = aiSettings,
                            )
                        }
                    } else {
                        combine(
                            session.currentUri,
                            session.state,
                            session.timePosMs,
                        ) { uri, snapshot, timePosMs ->
                            AiSubtitleSyncInput(
                                mediaUri = uri?.toString(),
                                mediaTitle = snapshot.mediaTitle,
                                audioTrackIndex = snapshot.tracks.firstOrNull {
                                    it.type == TrackType.AUDIO && it.isSelected
                                }?.id,
                                hasTracks = snapshot.tracks.isNotEmpty(),
                                positionMs = timePosMs,
                                playbackState = snapshot.playbackState,
                                settings = aiSettings,
                            )
                        }
                    }
                }
                .collect { input ->
                    val currentUri = input.mediaUri
                    if (input.playbackState == PlaybackState.ENDED) {
                        playbackGate.onUpdate(currentUri, input.playbackState, input.hasTracks)
                        lastDispatchedActive = false
                        controller.pause()
                        return@collect
                    }
                    val isActivePlayback = playbackGate.onUpdate(
                        uri = currentUri,
                        playbackState = input.playbackState,
                        hasTracks = input.hasTracks,
                    )
                    val shouldSync = isActivePlayback ||
                        lastDispatchedActive ||
                        !input.settings.enabled ||
                        input.playbackState == PlaybackState.IDLE ||
                        input.playbackState == PlaybackState.ERROR ||
                        currentUri.isNullOrBlank()
                    if (shouldSync) {
                        lastDispatchedActive = isActivePlayback && input.settings.enabled
                        controller.syncPlayback(
                            mediaUri = currentUri,
                            audioTrackIndex = input.audioTrackIndex,
                            positionMs = input.positionMs,
                            isActivePlayback = isActivePlayback,
                            settings = input.settings,
                            owner = owner,
                        )
                    }
                }
        }
    }

    fun isConfigured(aiSettings: AiSubtitleSettings): Boolean =
        aiSubtitleController?.isConfigured(aiSettings) == true

    fun isTranslationConfigured(aiSettings: AiSubtitleSettings): Boolean =
        aiSubtitleController?.isTranslationConfigured(aiSettings) == true

    fun isTranslationLocal(aiSettings: AiSubtitleSettings): Boolean =
        aiSubtitleController?.resolveTextTranslationEngine(aiSettings)?.backendKind ==
            AiSubtitleBackendKind.ON_DEVICE_LOCAL

    fun setScrubbing(active: Boolean) {
        aiSubtitleController?.setScrubbing(active)
    }

    fun onSeek(positionMs: Long) {
        aiSubtitleController?.onSeek(positionMs)
    }

    fun onSeekRelative(deltaMs: Long) {
        val controller = aiSubtitleController ?: return
        val targetMs = (session.timePosMs.value + deltaMs).coerceAtLeast(0L)
        controller.onSeek(targetMs)
    }

    fun onSeekToChapter(chapterTimeMsProvider: () -> Long?) {
        val controller = aiSubtitleController ?: return
        val chapterTimeMs = chapterTimeMsProvider()
        if (chapterTimeMs != null) {
            controller.onSeek(chapterTimeMs)
        } else {
            controller.setScrubbing(true)
        }
    }

    fun release() {
        aiSubtitleController?.cancelTextSubtitleTranslation()
        aiSubtitleController?.stop(owner = owner)
    }

    fun translateSelectedSubtitleTrack() {
        val controller = aiSubtitleController?.takeIf { aiSubtitlesEnabled } ?: return
        val startUri = session.currentUri.value ?: return
        val tracks = session.state.value.tracks
        val primaryTrack = tracks.firstOrNull {
            it.type == TrackType.SUBTITLE && it.isSelected && it.subtitleKind != SubtitleTrackKind.BITMAP
        } ?: return

        val externalFile = resolveReadableExternalSubtitleFile(primaryTrack)
        val embeddedOrdinal = if (externalFile == null) findEmbeddedTextSubtitleOrdinal(tracks, primaryTrack.id) else -1
        if (externalFile == null && embeddedOrdinal < 0) return

        val trackTitle = primaryTrack.title?.takeIf { it.isNotBlank() }
            ?: primaryTrack.lang?.uppercase()
            ?: "Sub #${primaryTrack.id}"
        val preferAss = externalFile == null && primaryTrack.subtitleKind == SubtitleTrackKind.TEXT_STYLED
        val mediaTitle = mediaTitleProvider()?.takeIf { it.isNotBlank() }
            ?: session.state.value.mediaTitle.takeIf { it.isNotBlank() }

        controller.startTextSubtitleTranslation(
            sourceFile = externalFile,
            extractEmbedded = if (externalFile == null) {
                { outFile -> session.extractSubtitleTrackToSrt(startUri, embeddedOrdinal, outFile.absolutePath) }
            } else {
                null
            },
            sourceFormatHint = externalFile?.extension ?: if (preferAss) "ass" else "srt",
            trackTitle = trackTitle,
            settings = settings.value.aiSubtitle,
            mediaTitle = mediaTitle,
            preferAssExtraction = preferAss,
            onCompleted = { outputFile, displayTitle ->
                if (session.currentUri.value == startUri) {
                    session.addExternalSubtitle(Uri.fromFile(outputFile), displayTitle = displayTitle)
                }
            },
        )
    }

    fun cancelTextSubtitleTranslation() {
        aiSubtitleController?.cancelTextSubtitleTranslation()
    }

    fun setEnabled(enabled: Boolean) {
        if (!aiSubtitlesEnabled) return
        scope.launch {
            settingsRepository.setAiSubtitleEnabled(enabled)
        }
    }

    fun updateOverlay(transform: (AiSubtitleOverlaySettings) -> AiSubtitleOverlaySettings) {
        if (!aiSubtitlesEnabled) return
        scope.launch {
            settingsRepository.updateAiSubtitleSettings { current ->
                current.copy(overlay = transform(current.overlay))
            }
        }
    }

    fun setShowBilingual(show: Boolean) {
        if (!aiSubtitlesEnabled) return
        scope.launch {
            settingsRepository.updateAiSubtitleSettings { it.copy(showBilingual = show) }
        }
    }

    suspend fun exportToExternalTrack(
        cacheDir: File,
        mediaTitle: String,
    ): Boolean {
        val srt = aiSubtitleController?.exportSrt(
            bilingual = settings.value.aiSubtitle.showBilingual,
        ).orEmpty()
        if (srt.isBlank()) return false

        val safeName = mediaTitle
            .trim()
            .ifBlank { "ai_subtitles" }
            .replace(Regex("""[\\/:*?"<>|]+"""), "_")
            .take(64)
        val outDir = File(cacheDir, "ai_subtitles").apply { mkdirs() }
        val tempFile = File(outDir, "$safeName.ai.srt")
        return try {
            tempFile.writeText(srt, Charsets.UTF_8)
            session.addExternalSubtitle(Uri.fromFile(tempFile))
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private data class AiSubtitleIdleState(
        val mediaTitle: String,
        val audioTrackIndex: Int?,
        val hasTracks: Boolean,
        val playbackState: PlaybackState,
    )

    private data class AiSubtitleSyncInput(
        val mediaUri: String?,
        val mediaTitle: String?,
        val audioTrackIndex: Int?,
        val hasTracks: Boolean,
        val positionMs: Long,
        val playbackState: PlaybackState,
        val settings: AiSubtitleSettings,
    )
}

/**
 * Filters stale READY states at the instant of an episode switch and transitional frames with no track-list yet,
 * avoiding repeated teardown/rebuild of the AI subtitle session during a switch.
 */
internal class AiSubtitlePlaybackGate {
    private var lastUri: String? = null
    private var readyUri: String? = null

    fun onUpdate(
        uri: String?,
        playbackState: PlaybackState,
        hasTracks: Boolean,
    ): Boolean {
        if (uri.isNullOrBlank() ||
            playbackState == PlaybackState.IDLE ||
            playbackState == PlaybackState.ERROR ||
            playbackState == PlaybackState.ENDED
        ) {
            readyUri = null
            lastUri = uri
            return false
        }

        if (uri != lastUri) {
            lastUri = uri
            readyUri = null
            return false
        }

        if (readyUri != uri && playbackState == PlaybackState.READY && hasTracks) {
            readyUri = uri
        }
        return readyUri != null && readyUri == uri
    }
}
