package dev.gyro.core.model

import dev.gyro.core.model.time.formatDuration
import java.util.Locale

/**
 * 本地视频媒体项数据模型
 */
data class VideoMediaItem(
    val id: Long,
    val uriString: String,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateModified: Long,
    val folderName: String,
    val mimeType: String? = null,
    /**
     * 所在文件夹的稳定标识，由数据源给出（MediaStore 用 RELATIVE_PATH，SAF 用父 document id）。
     *
     * 为空表示来源没有提供，调用方需回落到从 uri 推导。不要用 [folderName] 代替它：
     * 那是叶子目录名，不同父目录下的同名子目录会撞。
     */
    val folderKey: String? = null,
    val thumbnailUrl: String? = null,
    /** Per-item HTTP headers (for M3U entries: `#EXTVLCOPT` User-Agent / Referer). */
    val httpHeaders: Map<String, String> = emptyMap(),
) {
    /**
     * 与媒体库分组、隐藏、跳过标定完全一致的文件夹身份。
     *
     * 没有 folderKey 的行（历史数据、provider 缺列）退化为 `legacy:<目录名>`，
     * 前缀必须与 SQL 里的 `COALESCE(folderKey, 'legacy:' || folderName)` 一致，
     * 否则同一目录在「列表过滤」和「隐藏」两处会算出不同的 key。
     */
    val folderId: String get() = folderKey ?: "legacy:$folderName"

    /** 强类型文件夹身份，用于导航与过滤边界。 */
    val typedFolderId: FolderId get() = FolderId(folderId)

    /**
     * URI 字符串别名，便于直接使用字符串访问
     */
    val uri: String get() = uriString

    /**
     * 格式化时长 (如 05:24 或 01:23:45)
     */
    val formattedDuration: String
        get() = formatDuration(durationMs)

    /**
     * 格式化文件大小 (如 125.4 MB, 1.2 GB)
     */
    val formattedSize: String
        get() {
            if (sizeBytes <= 0) return "--"
            val kb = sizeBytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
                mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
                else -> String.format(Locale.US, "%.0f KB", kb)
            }
        }

    /**
     * 分辨率徽章 (如 4K, 1080P, 720P)
     */
    val resolutionBadge: String?
        get() = when {
            width >= 3840 || height >= 2160 -> "4K"
            width >= 2560 || height >= 1440 -> "2K"
            width >= 1920 || height >= 1080 -> "1080P"
            width >= 1280 || height >= 720 -> "720P"
            width > 0 && height > 0 -> "${height}P"
            else -> null
        }
}
