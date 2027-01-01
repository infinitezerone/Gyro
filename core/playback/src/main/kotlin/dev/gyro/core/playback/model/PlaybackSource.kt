package dev.gyro.core.playback.model

import android.net.Uri
import dev.gyro.core.model.VideoMediaItem

/** External subtitle attachment carried by a playback launch (e.g. intent `subs` extras). */
data class ExternalSubtitle(
    val uri: Uri,
    val title: String? = null,
    val select: Boolean = false,
)

/**
 * Describes the media source and queue strategy for [dev.gyro.core.playback.session.PlaybackSession.load].
 */
sealed interface PlaybackSource {
    /** Replaces the playback queue with [playlist] and starts playing [targetItem]. */
    data class FromPlaylist(
        val playlist: List<VideoMediaItem>,
        val targetItem: VideoMediaItem,
        val startPositionOverrideMs: Long? = null,
        val httpHeaders: Map<String, String> = emptyMap(),
        val externalSubtitles: List<ExternalSubtitle> = emptyList(),
        val preferOnline: Boolean = false,
    ) : PlaybackSource

    /**
     * Replaces the playback queue with a single item for [uri] and starts playing it.
     * When [displayTitle] is null or blank, the provider display name is resolved asynchronously
     * via `MediaRepository` instead of freezing a raw `content://` document ID.
     */
    data class Single(
        val uri: Uri,
        val displayTitle: String? = null,
        val skipIfAlreadyActive: Boolean = false,
        val startPositionOverrideMs: Long? = null,
        val httpHeaders: Map<String, String> = emptyMap(),
        val externalSubtitles: List<ExternalSubtitle> = emptyList(),
        val httpHeadersExplicit: Boolean = false,
        val preferOnline: Boolean = false,
        /** Poster image URL when the source (e.g. browser sniffer) already knows the cover. */
        val thumbnailUrl: String? = null,
    ) : PlaybackSource

    /**
     * Loads [uri] preserving the current playback queue (e.g. cursor step, retry, direct open).
     */
    data class UriItem(
        val uri: Uri,
        val displayTitle: String? = null,
        val initialWidth: Int = 0,
        val initialHeight: Int = 0,
        val skipIfAlreadyActive: Boolean = false,
        val startPositionOverrideMs: Long? = null,
        val preserveHwdecOverride: Boolean = false,
        /** True when reloading the same source for error/network recovery; preserves FILE-scoped controls. */
        val isRecoveryReload: Boolean = false,
        /**
         * Auth/UA headers for this request. Reloads (hwdec fallback, retry) must keep them: without
         * them a stream that needed `Authorization`/`Referer` fails on the second load as a
         * "decode error". Kept in memory only — never written to playback history.
         */
        val httpHeaders: Map<String, String> = emptyMap(),
        val preferOnline: Boolean = false,
    ) : PlaybackSource
}
