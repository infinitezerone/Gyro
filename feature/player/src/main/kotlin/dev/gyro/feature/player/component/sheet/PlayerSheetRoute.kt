package dev.gyro.feature.player.component.sheet

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import dev.gyro.core.playback.session.PlaylistRepeatMode

/**
 * The single route source for the player sheet (sheet home <-> focused single-level subpage, at most 2 levels, no back button).
 *
 * [titleRes] doubles as the subpage title, [parent] is always null or [SETTINGS_HUB], and [key] is used for debugging and state identity.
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

/** Cycles the playlist play mode: single -> sequential -> playlist loop -> single-track loop -> single. */
internal fun nextPlaylistRepeatMode(current: PlaylistRepeatMode): PlaylistRepeatMode = when (current) {
    PlaylistRepeatMode.STOP -> PlaylistRepeatMode.SEQUENTIAL
    PlaylistRepeatMode.SEQUENTIAL -> PlaylistRepeatMode.LOOP_ALL
    PlaylistRepeatMode.LOOP_ALL -> PlaylistRepeatMode.LOOP_ONE
    PlaylistRepeatMode.LOOP_ONE -> PlaylistRepeatMode.STOP
}
