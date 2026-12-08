package dev.gyro.core.domain.media

import dev.gyro.core.model.PlaybackProgress

/**
 * 过滤出当前仍然可达的播放记录。
 *
 * 播放历史会跨越权限变更存活：MediaStore 授权被撤销、SAF 目录被移除、部分授权里某几条被取消勾选，
 * 都会让历史里留下「点开也播不了」的幽灵条目。这里按 URI 来源判定可达性：
 *
 * - 远程与网络流记录（`gyrosmb://`、`https://` 等）不受本地授权影响，一律保留；
 * - `content://media/` 记录要求媒体权限，且必须仍出现在当前可见片库快照里；
 * - 其它 `content://` 记录只有持久化树授权（`/tree/`）且仍可见时才保留；
 * - 其余记录（自定义目录下的 `file://` 等）同样要求自定义目录授权与可见性。
 *
 * [visibleLibraryUris] 为 `null` 表示片库快照尚未就绪，此时只按授权状态判定，避免启动瞬间清空历史。
 */
fun filterAccessibleHistory(
    history: List<PlaybackProgress>,
    hasMediaPermission: Boolean,
    hasCustomFolders: Boolean,
    visibleLibraryUris: Set<String>?,
): List<PlaybackProgress> = history.filter { record ->
    if (record.isRemotePlayback) return@filter true
    val uri = record.uriString
    when {
        uri.startsWith("content://media/", ignoreCase = true) ->
            hasMediaPermission && (visibleLibraryUris == null || uri in visibleLibraryUris)
        uri.startsWith("content://", ignoreCase = true) -> {
            val isPersistentTree = uri.contains("/tree/", ignoreCase = true)
            isPersistentTree && hasCustomFolders && (visibleLibraryUris == null || uri in visibleLibraryUris)
        }
        else -> hasCustomFolders && (visibleLibraryUris == null || uri in visibleLibraryUris)
    }
}
