package dev.gyro.engine.api.controller

import dev.gyro.core.model.ChapterInfo
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Controller interface for audio, video, subtitle tracks, chapters and editions.
 */
interface TrackController {
    val tracks: StateFlow<List<TrackInfo>>
    val chapters: StateFlow<List<ChapterInfo>>
    val currentChapter: StateFlow<Int>
    val secondarySubId: StateFlow<Int>
    val editions: StateFlow<List<EditionInfo>>
        get() = EMPTY_EDITIONS
    val missingSubtitleFonts: StateFlow<List<String>>
        get() = EMPTY_MISSING_FONTS

    fun selectTrack(type: TrackType, id: Int)
    fun selectSecondarySubtitle(id: Int) = selectTrack(TrackType.SECONDARY_SUBTITLE, id)
    fun selectEdition(id: Int) {}
    fun addSubtitle(path: String, select: Boolean = true, title: String? = null)
    fun reloadSubtitle(id: Int? = null) {}
    fun removeSubtitle(id: Int? = null) {}
    fun addAudioTrack(path: String)
    fun clearMissingSubtitleFonts() {}

    private companion object {
        val EMPTY_EDITIONS = MutableStateFlow<List<EditionInfo>>(emptyList())
        val EMPTY_MISSING_FONTS = MutableStateFlow<List<String>>(emptyList())
    }
}
