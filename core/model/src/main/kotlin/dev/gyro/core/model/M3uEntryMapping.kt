package dev.gyro.core.model

/**
 * 把 M3U 条目映射成可播放的媒体项。
 *
 * 播放列表条目没有本地媒体元数据（时长、体积、分辨率都未知），因此这里统一填 0 / 空值，
 * 由播放器在真正打开后再补齐。分组名（`group-title`）复用为 `folderName`，
 * 让「继续观看」与详情页能显示来源分组。
 */
fun M3uEntry.toPlaylistMediaItem(): VideoMediaItem = VideoMediaItem(
    id = url.hashCode().toLong(),
    uriString = url,
    displayName = title,
    durationMs = 0L,
    sizeBytes = 0L,
    width = 0,
    height = 0,
    dateModified = 0L,
    folderName = groupTitle.orEmpty(),
    httpHeaders = httpHeaders,
)
