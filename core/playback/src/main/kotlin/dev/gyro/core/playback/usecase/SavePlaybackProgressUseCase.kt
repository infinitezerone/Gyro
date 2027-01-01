package dev.gyro.core.playback.usecase

import android.net.Uri
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.playback.session.SessionExternalSubtitleHolder
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.TrackType
import javax.inject.Inject

/**
 * Reusable single-method domain UseCase to snapshot and persist the active media's playback
 * position into [PlaybackHistoryRepository].
 *
 * When [expectedUri] is supplied, validates that the engine has not already transitioned to a
 * different URI before reading position/duration, preventing cross-video progress corruption.
 */
class SavePlaybackProgressUseCase @Inject constructor(
    private val engine: PlayerEngine,
    private val historyRepository: PlaybackHistoryRepository,
    private val externalSubtitleHolder: SessionExternalSubtitleHolder,
) {
    constructor(
        engine: PlayerEngine,
        historyRepository: PlaybackHistoryRepository,
    ) : this(engine, historyRepository, SessionExternalSubtitleHolder())
    operator fun invoke(expectedUri: Uri? = null) {
        val snapshot = engine.state.value
        val activeUri = snapshot.currentUri ?: return
        if (expectedUri != null && activeUri != expectedUri) return

        val curPos = engine.readCurrentPositionMs()
        val curDur = snapshot.durationMs
        val playbackState = engine.playbackState.value
        // Do not overwrite existing progress when exiting a failed pre-open/unloaded session.
        if (playbackState == PlaybackState.ERROR && (curPos < MIN_ERROR_SAVE_POSITION_MS || curDur <= 0L)) {
            return
        }
        // When mpv reaches EOF it resets time-pos to zero: if the automatic save at natural end (ENDED) stored 0,
        // the repository's 'local media progress <2s counts as an accidental touch' rule would wipe it -- erasing the whole history entry.
        // On finish always save the full duration so the record stays in Recent as finished and the next play starts from the beginning.
        val effectivePos = if (playbackState == PlaybackState.ENDED) {
            maxOf(curPos, curDur)
        } else {
            curPos
        }
        val isNetwork = PlaybackProgress.isNetworkStreamUri(activeUri.toString())
        if (curDur > 0L || isNetwork) {
            val savedAudioTrackId = snapshot.tracks
                .firstOrNull { it.type == TrackType.AUDIO && it.isSelected }
                ?.id
            val subTracks = snapshot.tracks.filter { it.type == TrackType.SUBTITLE }
            val savedSubTrackId = if (subTracks.isNotEmpty()) {
                subTracks.firstOrNull { it.isSelected }?.id ?: 0
            } else {
                null
            }
            val savedSecondarySubTrackId = snapshot.secondarySubId.takeIf {
                it > 0 && savedSubTrackId != null && savedSubTrackId > 0 && it != savedSubTrackId
            }
            // Always persist the state, even all-default: an explicit zero must survive as
            // "this file was zeroed on purpose", not collapse into "never adjusted" - the
            // engine resets these properties per file, so a lost zero would let the previous
            // file's values leak back in on the next open.
            historyRepository.saveProgress(
                activeUri,
                effectivePos,
                curDur,
                snapshot.mediaTitle,
                perFileState = PerFilePlaybackState(
                    subtitleDelaySec = snapshot.subtitleDelaySec,
                    audioDelaySec = snapshot.audioDelaySec,
                    audioTrackId = savedAudioTrackId,
                    subtitleTrackId = savedSubTrackId,
                    secondarySubtitleTrackId = savedSecondarySubTrackId,
                    externalSubtitles = externalSubtitleHolder.getForUri(activeUri),
                ),
                videoWidth = snapshot.videoDimensions.width,
                videoHeight = snapshot.videoDimensions.height,
                isHdr = snapshot.isHdr,
            )
        }
    }

    private companion object {
        const val MIN_ERROR_SAVE_POSITION_MS = 2_000L
    }
}
