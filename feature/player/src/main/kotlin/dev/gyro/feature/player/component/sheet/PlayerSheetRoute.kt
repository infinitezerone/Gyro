package dev.gyro.feature.player.component.sheet

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import dev.gyro.core.domain.session.PlaylistRepeatMode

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
    data object VIDEO_ENHANCE : PlayerSheetRoute(R.string.sheet_section_picture_enhance, SETTINGS_HUB, "video_enhance")
    data object VIDEO_COLOR : PlayerSheetRoute(R.string.settings_video_color_calibration, SETTINGS_HUB, "video_color")
    data object AUDIO : PlayerSheetRoute(R.string.settings_audio_track, SETTINGS_HUB, "audio")
    data object AUDIO_EFFECTS : PlayerSheetRoute(R.string.sheet_section_audio_effects, SETTINGS_HUB, "audio_effects")
    data object AUDIO_SYNC_OUTPUT : PlayerSheetRoute(R.string.sheet_section_audio_sync_output, SETTINGS_HUB, "audio_sync_output")
    data object SUBTITLES : PlayerSheetRoute(R.string.settings_subtitle_track, SETTINGS_HUB, "subtitles")
    data object SUBTITLE_SECONDARY : PlayerSheetRoute(R.string.track_secondary_subtitle, SETTINGS_HUB, "subtitle_secondary")
    data object SUBTITLE_STYLE : PlayerSheetRoute(R.string.sheet_section_sub_style, SETTINGS_HUB, "subtitle_style")
    data object SUBTITLE_FONTS_ENCODING : PlayerSheetRoute(R.string.sheet_section_sub_fonts_encoding, SETTINGS_HUB, "subtitle_fonts_encoding")
    data object ONLINE_SUBTITLES : PlayerSheetRoute(R.string.sub_online_search_title, SETTINGS_HUB, "online_subtitles")
    data object SPEED : PlayerSheetRoute(R.string.settings_playback_speed, SETTINGS_HUB, "speed")
    data object AB_LOOP : PlayerSheetRoute(R.string.ab_loop_title, SETTINGS_HUB, "ab_loop")
    data object SKIP : PlayerSheetRoute(R.string.skip_intro_outro_title, SETTINGS_HUB, "skip")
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
