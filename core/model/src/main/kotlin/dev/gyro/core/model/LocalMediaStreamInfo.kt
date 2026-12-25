package dev.gyro.core.model

data class AudioTrackSummary(
    val codec: String,
    val channelCount: Int,
    val sampleRateHz: Int,
    val language: String?,
)

data class LocalMediaStreamInfo(
    val videoCodec: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float? = null,
    val bitrateBps: Long = 0L,
    val hdrLabel: String? = null,
    val audioTracks: List<AudioTrackSummary> = emptyList(),
    val subtitleTrackCount: Int = 0,
    val durationMs: Long = 0L,
)
