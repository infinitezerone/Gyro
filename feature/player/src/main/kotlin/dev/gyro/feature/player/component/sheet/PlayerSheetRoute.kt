package dev.gyro.feature.player.component.sheet

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.feature.player.R as PlayerR

/**
 * 播放页抽屉的唯一路由来源（抽屉首页 <-> 专注单层子页，最多 2 层，无返回键）。
 *
 * [titleRes] 同时作为二级页标题，[parent] 始终为 null 或 [SETTINGS_HUB]，[key] 用于调试与状态标识。
 */
sealed class PlayerSheetRoute(
    @StringRes val titleRes: Int,
    val parent: PlayerSheetRoute?,
    val key: String,
) {
    data object SETTINGS_HUB : PlayerSheetRoute(R.string.settings_title, null, "settings_hub")
    data object VIDEO : PlayerSheetRoute(R.string.hub_group_video, SETTINGS_HUB, "video")
    data object AUDIO : PlayerSheetRoute(R.string.hub_group_audio, SETTINGS_HUB, "audio")
    data object SUBTITLES : PlayerSheetRoute(R.string.hub_group_subtitles, SETTINGS_HUB, "subtitles")
    data object ONLINE_SUBTITLES : PlayerSheetRoute(R.string.sub_online_search_title, SUBTITLES, "online_subtitles")
    data object SPEED : PlayerSheetRoute(R.string.settings_playback_speed, SETTINGS_HUB, "speed")
    data object SLEEP_TIMER : PlayerSheetRoute(R.string.sleep_timer_title, SETTINGS_HUB, "sleep_timer")
    data object AB_LOOP : PlayerSheetRoute(R.string.ab_loop_title, SETTINGS_HUB, "ab_loop")
    data object SKIP : PlayerSheetRoute(PlayerR.string.skip_intro_outro_short, SETTINGS_HUB, "skip")
    data object STATS_INFO : PlayerSheetRoute(R.string.page_stats_info, SETTINGS_HUB, "stats_info")
    data object PLAYLIST : PlayerSheetRoute(R.string.page_playlist, SETTINGS_HUB, "playlist")
    data object CHAPTERS : PlayerSheetRoute(R.string.page_chapters, SETTINGS_HUB, "chapters")
}

/**
 * 循环切换列表播放模式：单集播放 -> 顺序连播 -> 列表循环 -> 单片循环 -> 单集播放。
 */
internal fun nextPlaylistRepeatMode(current: PlaylistRepeatMode): PlaylistRepeatMode = when (current) {
    PlaylistRepeatMode.STOP -> PlaylistRepeatMode.SEQUENTIAL
    PlaylistRepeatMode.SEQUENTIAL -> PlaylistRepeatMode.LOOP_ALL
    PlaylistRepeatMode.LOOP_ALL -> PlaylistRepeatMode.LOOP_ONE
    PlaylistRepeatMode.LOOP_ONE -> PlaylistRepeatMode.STOP
}

/**
 * 根据返回栈深度严格判断是前进转场还是返回转场，避免仅按目标路由硬编码导致二级返回动画反向。
 */
internal fun isBackTransition(previousDepth: Int, targetDepth: Int): Boolean =
    targetDepth < previousDepth
