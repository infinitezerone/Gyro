package dev.gyro.core.model

/**
 * 远程目录中的一个条目。
 *
 * [path] 为相对来源根的规范路径（`/` 分隔、以 `/` 开头、无尾斜杠），根目录为空串。
 */
data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val thumbnailUrl: String? = null,
) {
    /** 是否为可播放的视频文件。 */
    val isPlayableVideo: Boolean
        get() = !isDirectory && VideoFileTypes.isPlayableVideo(name)

    /** 去掉扩展名的展示标题（不可播放文件保留原名）。 */
    val displayTitle: String
        get() = if (isPlayableVideo) VideoFileTypes.stripExtension(name) else name
}
