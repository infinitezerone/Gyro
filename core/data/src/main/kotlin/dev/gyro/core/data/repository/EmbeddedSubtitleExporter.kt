package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.EmbeddedSubtitleTrack

/**
 * Probes and exports embedded text subtitle tracks from local media containers.
 */
interface EmbeddedSubtitleExporter {
    suspend fun listTextSubtitleTracks(mediaUri: Uri): List<EmbeddedSubtitleTrack>

    /**
     * Extracts [track] from [mediaUri] and writes it to [targetUri].
     * Returns extracted cue count (> 0 on success), or <= 0 on failure.
     */
    suspend fun exportTrackToUri(
        mediaUri: Uri,
        track: EmbeddedSubtitleTrack,
        preferAss: Boolean,
        targetUri: Uri,
    ): Int
}
