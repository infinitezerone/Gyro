package dev.gyro.player.external

import dev.gyro.core.model.VideoMediaItem

/**
 * 单例会话是否仍在播某个外部请求的内容。
 *
 * 外部播放器存活期间，用户可以从它跳进主 App 点开别的视频。此时会话已经换了主人，
 * 结束会话或回报播放位置都必须先确认这一点，否则退出外部播放器会杀掉主 App 的播放，
 * 或把别人的进度当成自己的结果回传。
 *
 * 判据是该请求的 uri 是否还在会话播放列表里。单集播放时列表只有它自己，
 * 播放列表请求时则允许列表内换集——两种情况下这个请求都仍是会话的主人。
 */
internal fun playlistContainsUri(items: List<VideoMediaItem>, uriString: String?): Boolean {
    if (uriString.isNullOrBlank()) return false
    return items.any { it.uriString == uriString }
}
