package dev.gyro.core.data.repository

import android.net.Uri

/**
 * Whether companion subtitles in [videoUri]'s parent directory can already be discovered
 * automatically without an extra SAF folder grant, plus an optional [initialDocumentUri]
 * pre-positioned at that folder for [androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree].
 */
data class SubtitleFolderCoverage(
    val isCovered: Boolean,
    val initialDocumentUri: Uri? = null,
)

/**
 * Repository interface for scanning and opening external/companion subtitle files.
 * Implementations must guarantee all suspend operations are main-safe and leak-free on cancellation.
 */
interface SubtitleRepository {
    /**
     * Checks whether [videoUri]'s directory is already readable for companion subtitle auto-matching
     * (via direct file path, SAF tree URI, or an already-granted ancestor SAF folder).
     */
    suspend fun inspectSubtitleFolderCoverage(videoUri: Uri): SubtitleFolderCoverage =
        SubtitleFolderCoverage(isCovered = true)
    /**
     * Scans for companion subtitles (.srt, .ass, .ssa, .vtt) matching [videoUri] without
     * prematurely opening file descriptors.
     */
    suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String? = null): List<Uri>

    /**
     * Opens [subtitleUri] on the IO dispatcher and passes the mpv target path or `fdclose://`
     * descriptor to [consume]. If [consume] returns `false` or throws (including cancellation),
     * any detached descriptor is immediately reclaimed and closed so native FDs never leak.
     */
    suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean = false

    /**
     * Opens [audioUri] on the IO dispatcher and passes the mpv target path or `fdclose://`
     * descriptor to [consume]. Reclaims descriptors immediately if [consume] returns `false` or throws.
     */
    suspend fun openAudioTrack(audioUri: Uri, consume: suspend (String) -> Boolean): Boolean = false
}
