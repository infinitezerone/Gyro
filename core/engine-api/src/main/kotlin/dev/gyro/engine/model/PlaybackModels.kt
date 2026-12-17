package dev.gyro.engine.model

enum class PlaybackState {
    IDLE,
    BUFFERING,
    READY,
    ENDED,
    ERROR
}

data class VideoDimensions(
    val width: Int = 0,
    val height: Int = 0
) {
    val aspectRatio: Float
        get() = if (height > 0) width.toFloat() / height.toFloat() else 16f / 9f
}

enum class TrackType {
    VIDEO,
    AUDIO,
    SUBTITLE,
    SECONDARY_SUBTITLE,
    UNKNOWN
}

data class TrackInfo(
    val id: Int,
    val type: TrackType,
    val title: String?,
    val lang: String?,
    val isSelected: Boolean,
    val codec: String = "",
    val subtitleKind: SubtitleTrackKind = SubtitleTrackKind.fromCodec(codec),
    val demuxDurationSec: Double? = null,
    val demuxFps: Double? = null,
    val demuxBitrate: Long? = null,
)

/**
 * Container/playlist edition exposed by mpv (`edition-list`), used for HLS multi-bitrate
 * variants or MPEG-TS multi-program streams.
 */
data class EditionInfo(
    val id: Int,
    val title: String,
    val isDefault: Boolean = false,
    val isSelected: Boolean = false,
)

/** Physical kind of a subtitle track, deciding which subtitle style settings can apply. */
enum class SubtitleTrackKind {
    /** Plain text track (subrip, mov_text, webvtt, ...): mpv styling always applies. */
    TEXT_PLAIN,

    /** Scripted text track (ASS/SSA): mpv styling applies only with sub-ass-override. */
    TEXT_STYLED,

    /** Bitmap track (PGS/VobSub/DVB): rendered images; text styling can never apply. */
    BITMAP;

    companion object {
        /** Bitmap subtitles can never be restyled, whatever the override mode is. */
        private val BITMAP_CODECS = listOf(
            "hdmv_pgs_subtitle",
            "pgs",
            "dvb_subtitle",
            "dvd_subtitle",
            "vobsub",
            "xsub",
            "dvb_teletext",
        )

        /**
         * Classifies an mpv `track-list` codec string. Blank or unknown codecs are treated as
         * plain text so external SRT additions keep full styling controls.
         */
        fun fromCodec(raw: String?): SubtitleTrackKind {
            val codec = raw?.trim()?.lowercase() ?: return TEXT_PLAIN
            return when {
                BITMAP_CODECS.any(codec::contains) -> BITMAP
                codec == "ass" || codec == "ssa" -> TEXT_STYLED
                else -> TEXT_PLAIN
            }
        }
    }
}

enum class ResizeMode {
    FIT,
    CROP,
    STRETCH,
    ASPECT_16_9,
    ASPECT_4_3
}

/**
 * Live audio passthrough negotiation state derived from active `AudioDeviceInfo` capabilities.
 */
data class AudioPassthroughStatus(
    val enabled: Boolean = false,
    val isSupported: Boolean = true,
    val negotiatedCodecs: List<String> = emptyList(),
    val outputDeviceName: String = "",
) {
    val spdifOptionValue: String
        get() = if (enabled && isSupported) negotiatedCodecs.joinToString(",") else ""
}
