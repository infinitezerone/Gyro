package dev.gyro.engine.api.controller

import dev.gyro.core.model.ChapterInfo
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.flow.StateFlow

/**
 * Controller interface for audio, video, subtitle tracks and chapter navigation.
 */
interface TrackController {
    val tracks: StateFlow<List<TrackInfo>>
    val chapters: StateFlow<List<ChapterInfo>>
    val currentChapter: StateFlow<Int>
    val secondarySubId: StateFlow<Int>

    fun selectTrack(type: TrackType, id: Int)
    fun selectSecondarySubtitle(id: Int) = selectTrack(TrackType.SECONDARY_SUBTITLE, id)
    fun addSubtitle(path: String, select: Boolean = true, title: String? = null)
    fun addAudioTrack(path: String)
}
