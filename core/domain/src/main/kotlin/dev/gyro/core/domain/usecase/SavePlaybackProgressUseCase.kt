package dev.gyro.core.domain.usecase

import android.net.Uri
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.engine.api.PlayerEngine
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
) {
    operator fun invoke(expectedUri: Uri? = null) {
        val snapshot = engine.state.value
        val activeUri = snapshot.currentUri ?: return
        if (expectedUri != null && activeUri != expectedUri) return

        val curPos = engine.timePosMs.value
        val curDur = snapshot.durationMs
        if (curDur > 0L) {
            // Always persist the state, even all-default: an explicit zero must survive as
            // "this file was zeroed on purpose", not collapse into "never adjusted" - the
            // engine resets these properties per file, so a lost zero would let the previous
            // file's values leak back in on the next open.
            historyRepository.saveProgress(
                activeUri,
                curPos,
                curDur,
                snapshot.mediaTitle,
                perFileState = PerFilePlaybackState(
                    subtitleDelaySec = snapshot.subtitleDelaySec,
                    audioDelaySec = snapshot.audioDelaySec,
                    speed = snapshot.speed,
                    abLoopASeconds = snapshot.abLoopASeconds,
                    abLoopBSeconds = snapshot.abLoopBSeconds,
                ),
            )
        }
    }
}
