package dev.gyro.core.model

/**
 * Maps M3U entries to playable media items.
 *
 * Playlist entries carry no local media metadata (duration, size, resolution all unknown), so zeros / empties are filled here
 * and the player fills them in once opened. The group name (`group-title`) is reused as `folderName`,
 * so 'Continue watching' and detail pages can show the source group.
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
