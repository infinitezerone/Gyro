package dev.gyro.core.ui

import android.net.Uri
import androidx.core.net.toUri
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem

/**
 * 目录快捷方式：远程 URI 但末段不是可播视频文件名。
 */
fun isDirectoryShortcut(node: FavoriteNode): Boolean {
    val path = RemoteUri.path(node.targetUri)
    return path != null && !VideoFileTypes.isPlayableVideo(path.substringAfterLast('/'))
}

/**
 * 收藏/播单条目被点击后的统一动作分发。
 *
 * 同一条目可能指向本地文件、远程可播视频或远程目录，三者该走的出口完全不同，
 * 所以把判定收在一处：播单 Tab 与搜索结果页共用它，避免两边行为漂移。
 *
 * [siblings] 用来构造同目录播放队列；为空时退化为单曲播放。
 */
fun playFavoriteItem(
    node: FavoriteNode,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (String, String?) -> Unit,
    siblings: List<FavoriteNode> = emptyList(),
) {
    val uri = node.targetUri
    fun FavoriteNode.toPlayableMediaItem(): VideoMediaItem = VideoMediaItem(
        id = targetUri.hashCode().toLong(),
        uriString = targetUri,
        displayName = title,
        durationMs = 0,
        sizeBytes = 0,
        width = 0,
        height = 0,
        dateModified = 0,
        folderName = "",
        folderKey = parentId?.takeIf { it.isNotBlank() }?.let { "collection:$it" },
    )

    val mediaItem = node.toPlayableMediaItem()
    when {
        RemoteUri.isRemoteUri(uri) -> {
            val fileName = RemoteUri.path(uri)?.substringAfterLast('/').orEmpty()
            if (VideoFileTypes.isPlayableVideo(fileName)) {
                val queue = playableSiblingQueue(mediaItem, siblings) { it.toPlayableMediaItem() }
                onPlayVideo(mediaItem, queue)
            } else {
                val sourceId = RemoteUri.sourceId(uri) ?: return
                onOpenRemoteBrowser(sourceId, RemoteUri.path(uri))
            }
        }
        uri.startsWith("content://", ignoreCase = true) ||
            uri.startsWith("file://", ignoreCase = true) ||
            node.parentId != null ||
            siblings.count { !it.isFolder && !isDirectoryShortcut(it) } > 1 -> {
            val queue = playableSiblingQueue(mediaItem, siblings) { it.toPlayableMediaItem() }
            onPlayVideo(mediaItem, queue)
        }
        else -> onOpenUri(uri.toUri())
    }
}

private inline fun playableSiblingQueue(
    target: VideoMediaItem,
    siblings: List<FavoriteNode>,
    toItem: (FavoriteNode) -> VideoMediaItem,
): List<VideoMediaItem> {
    val queue = siblings.filter { !it.isFolder && !isDirectoryShortcut(it) }.map(toItem)
    return if (queue.any { it.uriString == target.uriString }) queue else listOf(target)
}
