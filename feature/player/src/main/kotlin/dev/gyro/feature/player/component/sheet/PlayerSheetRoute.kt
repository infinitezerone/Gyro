package dev.gyro.feature.player.component.sheet

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import dev.gyro.core.playback.session.PlaylistRepeatMode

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
    data object QUALITY : PlayerSheetRoute(R.string.player_quality_title, SETTINGS_HUB, "quality")
    data object AUDIO : PlayerSheetRoute(R.string.hub_group_audio, SETTINGS_HUB, "audio")
    data object SUBTITLES : PlayerSheetRoute(R.string.hub_group_subtitles, SETTINGS_HUB, "subtitles")
    data object ONLINE_SUBTITLES : PlayerSheetRoute(R.string.sub_online_search_title, SUBTITLES, "online_subtitles")
    data object AI_SUBTITLES : PlayerSheetRoute(R.string.ai_subtitle_panel_title, SUBTITLES, "ai_subtitles")
    data object DANMAKU : PlayerSheetRoute(R.string.hub_group_danmaku, SETTINGS_HUB, "danmaku")
    data object DANMAKU_SEARCH : PlayerSheetRoute(R.string.danmaku_search_online, DANMAKU, "danmaku_search")
    data object DANMAKU_SERVICE : PlayerSheetRoute(R.string.danmaku_service_title, DANMAKU, "danmaku_service")
    data object SPEED : PlayerSheetRoute(R.string.settings_playback_speed, SETTINGS_HUB, "speed")
    data object SLEEP_TIMER : PlayerSheetRoute(R.string.sleep_timer_title, SETTINGS_HUB, "sleep_timer")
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
