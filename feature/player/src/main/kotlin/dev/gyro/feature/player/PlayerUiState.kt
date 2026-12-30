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
 * 播放列表的 UI 投影。
 *
 * [hasNext] 与 `Playlist.hasNext` 同义：由当前索引与列表长度推导，不在 UI 侧再摸 `Playlist`。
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
 * 主屏播放器的慢变投影：直接持有 UI 可消费的 [PlaybackSnapshot]，不再逐字段复制；
 * 会话独立慢流只补充 snapshot 没有的字段。
 *
 * 高频时钟（timePosMs / bufferedPosMs）刻意放在 [PlayerTimelineUiState]，
 * 睡眠定时器的 1Hz 倒计时放在 [PlayerSleepTimerUiState]（避免每秒触发整屏重组），
 * 诊断遥测仍走独立的 `PlaybackDiagnostics`，不进入本对象。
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
     * false 只出现在 `stateIn` 的初始占位值：投影尚未从会话收到第一帧。
     * 首帧用它压住空态浮层，避免重进播放页时闪一帧"无内容"。
     */
    val isHydrated: Boolean = false,
)

/** 高频进度时钟：mpv `time-pos` / 缓存进度按帧级变化，必须与 [PlayerPlaybackUiState] 分开。 */
@Immutable
data class PlayerTimelineUiState(
    val timePosMs: Long = 0L,
    val bufferedPosMs: Long = 0L,
)

/**
 * 睡眠定时器的独立投影：`AfterDuration` 的倒计时每秒变化，不能放进主投影；
 * 只在定时器相关 UI 可见时被采集。
 */
@Immutable
data class PlayerSleepTimerUiState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val secondsRemaining: Long = 0L,
)

/**
 * [PlayerPlaybackUiState] 中不来自 [PlaybackSnapshot] 的会话字段，供 ViewModel 的 combine 聚合。
 */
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

/**
 * 纯映射：快照 + 会话独立流 → 主屏 UI 投影。不做任何 IO 或状态缓存。
 */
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
 * 片头/片尾设定按剧集（所在文件夹）保存；识别不到文件夹标识的视频不参与标定，
 * 抽屉和逐帧画廊都要隐藏入口，因此判定只留这一处。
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
