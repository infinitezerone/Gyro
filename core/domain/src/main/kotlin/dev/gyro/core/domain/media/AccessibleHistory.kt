package dev.gyro.core.domain.media

import dev.gyro.core.model.PlaybackProgress

/**
 * Filter playback history down to what is still reachable.
 *
 * History survives permission changes: revoking MediaStore access, removing an SAF folder or unchecking items in a partial grant
 * can leave ghost entries that cannot play when tapped. Reachability is decided by URI source:
 *
 * - remote and network records (`gyrosmb://`, `https://`, etc.) are unaffected by local grants and always kept;
 * - `content://media/` records require media permission and must still appear in the visible library snapshot;
 * - other `content://` records are kept only with a persisted tree grant (`/tree/`) and while still visible;
 * - all remaining records (e.g. `file://` under custom folders) likewise require custom folder access and visibility.
 *
 * [visibleLibraryUris] `null` means the library snapshot is not ready yet; judge by grant state only, avoiding a history wipe at startup.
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
