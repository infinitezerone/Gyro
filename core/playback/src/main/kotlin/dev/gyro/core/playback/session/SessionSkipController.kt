package dev.gyro.core.playback.session

import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import kotlinx.coroutines.flow.StateFlow

/**
 * Session-scoped intro/outro skip calibration and unified foreground/background auto-skip
 * controller exposed on [PlaybackSession].
 */
interface SessionSkipController {
    val currentProfile: StateFlow<SkipProfile?>
    val suppressedAutoSkipKinds: StateFlow<Set<SkipSegmentKind>>
    fun saveCalibration(intro: SkipRange?, outro: SkipRange?)
    fun clearCalibration()
    fun performSkip(kind: SkipSegmentKind, endMs: Long)
    fun undoAutoSkip(kind: SkipSegmentKind, fromPositionMs: Long)
    fun suppressAutoSkipForCurrentItem(kind: SkipSegmentKind)
    fun setCalibrationOpen(open: Boolean)
}
