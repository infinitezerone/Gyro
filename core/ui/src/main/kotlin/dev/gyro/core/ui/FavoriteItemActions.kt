package dev.gyro.core.ui

import android.net.Uri
import androidx.core.net.toUri
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem

/** Directory shortcut: a remote URI whose last segment is not a playable video file name. */
fun isDirectoryShortcut(node: FavoriteNode): Boolean {
    val path = RemoteUri.path(node.targetUri)
    return path != null && !VideoFileTypes.isPlayableVideo(path.substringAfterLast('/'))
}

/**
 * Unified action dispatch after a favorite/playlist item is tapped.
 *
 * The same item may point at a local file, a playable remote video or a remote directory, each with a completely different exit;
 * so the decision lives in one place: the playlist tab and the search results page share it to avoid drift.
 *
 * [siblings] builds the same-directory playback queue; when empty it degrades to single playback.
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
