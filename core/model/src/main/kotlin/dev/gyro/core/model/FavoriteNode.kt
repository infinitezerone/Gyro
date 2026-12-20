package dev.gyro.core.model

/**
 * 收藏夹虚拟目录节点（自引用树）。
 *
 * [isFolder] = true 为用户自建的收藏子文件夹（[targetUri] 为空）；否则是一条收藏快捷方式，
 * [targetUri] 指向真实内容——http 网络流、content:// 本地视频，或 gyrodav / gyrosmb 的
 * 远程视频与目录。删除只删节点本身，不动源内容。
 */
data class FavoriteNode(
    val id: String,
    val parentId: String?,
    val isFolder: Boolean,
    val title: String,
    val targetUri: String = "",
    val createdAtEpochMs: Long,
    /** Canonical media identity; folder nodes keep empty. Defaults to legacy uri-string key. */
    val identity: String = targetUri,
)

/** 收藏夹整体概览（首页入口卡的「N 个文件夹 · M 项」计数）。 */
data class FavoritesOverview(
    val folderCount: Int,
    val itemCount: Int,
) {
    val isEmpty: Boolean get() = folderCount == 0 && itemCount == 0
}
