package dev.gyro.feature.player

import android.net.Uri
import androidx.compose.runtime.Immutable
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.core.playback.session.PlaylistRepeatMode
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipScopeKeys
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.RenderBackendState

/**
 * UI projection of the playlist.
 *
 * [hasNext] is synonymous with `Playlist.hasNext`: derived from the current index and list length, never reaching into `Playlist` from the UI.
 */
@Immutable
data class PlayerPlaylistUiState(
    val items: List<VideoMediaItem> = emptyList(),
    val currentIndex: Int = -1,
    val repeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
) {
    val hasNext: Boolean
        get() = currentIndex >= 0 && currentIndex < items.size - 1
}

/**
 * Slow-changing projection of the main player screen: directly holds the UI-consumable [PlaybackSnapshot] instead of copying field by field;
 * the session's independent slow flows only add fields missing from snapshot.
 *
 * High-frequency clocks (timePosMs / bufferedPosMs) deliberately live in [PlayerTimelineUiState],
 * and the 1Hz sleep timer countdown in [PlayerSleepTimerUiState] (avoiding full-screen recomposition every second);
 * diagnostic telemetry stays in its own `PlaybackDiagnostics` and does not enter this object.
 */
@Immutable
data class PlayerPlaybackUiState(
    val snapshot: PlaybackSnapshot = PlaybackSnapshot(),
    val failureReason: PlaybackFailureReason? = null,
    val isRetrying: Boolean = false,
    val renderBackendNotice: RenderBackendNotice = RenderBackendNotice.None,
    val skipProfile: SkipProfile? = null,
    val suppressedAutoSkipKinds: Set<SkipSegmentKind> = emptySet(),
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val castSessionState: CastSessionState = CastSessionState.Disconnected,
    val castDevices: List<CastDevice> = emptyList(),
    val isCastScanning: Boolean = false,
    val playlist: PlayerPlaylistUiState = PlayerPlaylistUiState(),
        /**
     * false only appears as the initial placeholder of `stateIn`: the projection has not yet received the first frame from the session.
     * The first frame uses it to suppress the empty-state overlay, avoiding a flash of 'no content' when re-entering the player.
     */
    val isHydrated: Boolean = false,
)

/** High-frequency progress clock: mpv `time-pos` / buffered progress change per frame and must stay separate from [PlayerPlaybackUiState]. */
@Immutable
data class PlayerTimelineUiState(
    val timePosMs: Long = 0L,
    val bufferedPosMs: Long = 0L,
)

/**
 * Separate projection for the sleep timer: the `AfterDuration` countdown changes every second and cannot live in the main projection;
 * only collected while timer-related UI is visible.
 */
@Immutable
data class PlayerSleepTimerUiState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val secondsRemaining: Long = 0L,
)

/** Session fields in [PlayerPlaybackUiState] that do not come from [PlaybackSnapshot], for the ViewModel combine. */
internal data class PlayerPlaybackExtras(
    val failureReason: PlaybackFailureReason? = null,
    val isRetrying: Boolean = false,
    val skipProfile: SkipProfile? = null,
    val suppressedAutoSkipKinds: Set<SkipSegmentKind> = emptySet(),
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val renderBackendState: RenderBackendState = RenderBackendState(),
    val castSessionState: CastSessionState = CastSessionState.Disconnected,
    val castDevices: List<CastDevice> = emptyList(),
    val isCastScanning: Boolean = false,
    val playlistItems: List<VideoMediaItem> = emptyList(),
    val playlistIndex: Int = -1,
    val playlistRepeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
)

/** Pure mapping: snapshot + session-specific flows -> main screen UI projection. No IO or state caching. */
internal fun PlaybackSnapshot.toPlayerPlaybackUiState(
    extras: PlayerPlaybackExtras,
): PlayerPlaybackUiState = PlayerPlaybackUiState(
    snapshot = this,
    failureReason = extras.failureReason,
    isRetrying = extras.isRetrying,
    renderBackendNotice = renderBackendNoticeOf(extras.renderBackendState),
    skipProfile = extras.skipProfile,
    suppressedAutoSkipKinds = extras.suppressedAutoSkipKinds,
    mpvConfOverriddenKeys = extras.mpvConfOverriddenKeys,
    castSessionState = extras.castSessionState,
    castDevices = extras.castDevices,
    isCastScanning = extras.isCastScanning,
    playlist = PlayerPlaylistUiState(
        items = extras.playlistItems,
        currentIndex = extras.playlistIndex,
        repeatMode = extras.playlistRepeatMode,
    ),
    isHydrated = true,
)

/**
 * Intro/outro calibration is saved per series (containing folder); videos without an identifiable folder do not take part,
 * so both the sheet and the frame-by-frame gallery must hide the entry; therefore the decision lives in this single place.
 */
internal fun isSkipCalibrationAvailable(
    activeUri: Uri?,
    playlist: List<VideoMediaItem>,
): Boolean {
    val uriString = activeUri?.toString().orEmpty()
    if (uriString.isBlank()) return false
    val item = playlist.firstOrNull { it.uriString == uriString }
    return SkipScopeKeys.series(
        uriString = uriString,
        folderName = item?.folderName.orEmpty(),
        folderKey = item?.folderKey,
    ) != null
}
