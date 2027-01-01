package dev.gyro.feature.player

import dev.gyro.core.model.PlaybackProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Playlist / chapter panel state; subscribes to timeline only while the panel is visible. */
internal class PlayerQueuePanelStateHolder(
    scope: CoroutineScope,
    playback: StateFlow<PlayerPlaybackUiState>,
    playlistProgress: StateFlow<Map<String, PlaybackProgress>>,
    timeline: StateFlow<PlayerTimelineUiState>,
) {
    private val started = SharingStarted.WhileSubscribed(5_000)

    val playlist: StateFlow<PlayerPlaylistPanelUiState?> = combine(
        playback,
        playlistProgress,
        timeline,
    ) { playback, playlistProgress, timeline ->
        toPlayerPlaylistPanelUiState(playback, playlistProgress, timeline)
    }.stateIn<PlayerPlaylistPanelUiState?>(scope, started, null)

    val chapters: StateFlow<PlayerChaptersPanelUiState?> = combine(playback, timeline) { playback, timeline ->
        toPlayerChaptersPanelUiState(playback, timeline)
    }.stateIn<PlayerChaptersPanelUiState?>(scope, started, null)
}
