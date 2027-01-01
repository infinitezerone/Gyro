package dev.gyro.core.model

/**
 * Favorites virtual directory node (self-referencing tree).
 *
 * [isFolder] = true marks a user-created favorite subfolder ([targetUri] empty); otherwise it is a favorite shortcut
 * whose [targetUri] points at real content: an http network stream, a content:// local video, or a gyrodav / gyrosmb
 * remote video or directory. Deleting removes only the node itself, never the source content.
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

/** Favorites overview (the 'N folders · M items' count on the home entry card). */
data class FavoritesOverview(
    val folderCount: Int,
    val itemCount: Int,
) {
    val isEmpty: Boolean get() = folderCount == 0 && itemCount == 0
}
