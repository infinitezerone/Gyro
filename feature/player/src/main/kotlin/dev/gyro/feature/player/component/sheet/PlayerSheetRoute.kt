package dev.gyro.feature.player.component.sheet

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import dev.gyro.core.domain.session.PlaylistRepeatMode

/**
 * 播放页抽屉的唯一路由来源（主菜单 -> 领域页 -> 专项子页）。
 *
 * [titleRes] 同时作为二级页标题，[parent] 决定返回层级，[key] 用于调试与状态标识。
 */
sealed class PlayerSheetRoute(
    @StringRes val titleRes: Int,
    val parent: PlayerSheetRoute?,
    val key: String,
) {
    data object SETTINGS_HUB : PlayerSheetRoute(R.string.settings_title, null, "settings_hub")
    data object VIDEO : PlayerSheetRoute(R.string.hub_group_video, SETTINGS_HUB, "video")
    data object VIDEO_ENHANCE : PlayerSheetRoute(R.string.sheet_section_picture_enhance, VIDEO, "video_enhance")
    data object VIDEO_COLOR : PlayerSheetRoute(R.string.settings_video_color_calibration, VIDEO, "video_color")
    data object VIDEO_DECODER : PlayerSheetRoute(R.string.settings_default_hwdec, VIDEO, "video_decoder")
    data object AUDIO : PlayerSheetRoute(R.string.hub_group_audio, SETTINGS_HUB, "audio")
    data object AUDIO_EFFECTS : PlayerSheetRoute(R.string.sheet_section_audio_effects, AUDIO, "audio_effects")
    data object AUDIO_SYNC_OUTPUT : PlayerSheetRoute(R.string.sheet_section_audio_sync_output, AUDIO, "audio_sync_output")
    data object SUBTITLES : PlayerSheetRoute(R.string.hub_group_subtitles, SETTINGS_HUB, "subtitles")
    data object SUBTITLE_SECONDARY : PlayerSheetRoute(R.string.track_secondary_subtitle, SUBTITLES, "subtitle_secondary")
    data object SUBTITLE_STYLE : PlayerSheetRoute(R.string.sheet_section_sub_style, SUBTITLES, "subtitle_style")
    data object SUBTITLE_DELAY : PlayerSheetRoute(R.string.sync_sub_delay, SUBTITLES, "subtitle_delay")
    data object SUBTITLE_FONTS_ENCODING : PlayerSheetRoute(R.string.sheet_section_sub_fonts_encoding, SUBTITLES, "subtitle_fonts_encoding")
    data object ONLINE_SUBTITLES : PlayerSheetRoute(R.string.sub_online_search_title, SUBTITLES, "online_subtitles")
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
