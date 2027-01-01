package dev.gyro.core.model

/**
 * One entry in a remote directory.
 *
 * [path] is the canonical path relative to the source root (`/` separated, leading `/`, no trailing slash); the root is an empty string.
 */
data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val thumbnailUrl: String? = null,
) {
    /** Whether this is a playable video file. */
    val isPlayableVideo: Boolean
        get() = !isDirectory && VideoFileTypes.isPlayableVideo(name)

    /** Display title without the extension (non-playable files keep the original name). */
    val displayTitle: String
        get() = if (isPlayableVideo) VideoFileTypes.stripExtension(name) else name
}
