package dev.gyro.engine.media

import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.engine.state.PlaybackStore

object MediaInfoExtractor {
    private data class DemuxMetrics(
        val videoFps: Double = 0.0,
        val videoBitrate: Long = 0L,
        val audioBitrate: Long = 0L,
    )

    private fun extractDemuxMetrics(bridge: MpvNativeBridge): DemuxMetrics {
        var videoDemuxFps = 0.0
        var videoDemuxBitrate = 0L
        var audioDemuxBitrate = 0L
        val trackCount = bridge.getLong("track-list/count") ?: 0L
        for (i in 0 until trackCount) {
            if (bridge.getBoolean("track-list/$i/selected") != true) continue
            when (bridge.getPropertyString("track-list/$i/type")?.trim()?.lowercase()) {
                "video" -> {
                    videoDemuxFps = bridge.getDouble("track-list/$i/demux-fps")
                        ?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                    videoDemuxBitrate = bridge.getLong("track-list/$i/demux-bitrate")
                        ?.takeIf { it > 0L } ?: 0L
                }
                "audio" -> {
                    audioDemuxBitrate = bridge.getLong("track-list/$i/demux-bitrate")
                        ?.takeIf { it > 0L } ?: 0L
                }
            }
        }
        return DemuxMetrics(videoDemuxFps, videoDemuxBitrate, audioDemuxBitrate)
    }

    private fun formatDimensions(width: Long, height: Long): String =
        if (width > 0L && height > 0L) "$width x $height" else ""

    private fun MpvNativeBridge.str(key: String, fallbackKey: String? = null): String {
        val primary = getPropertyString(key)
        if (primary != null) return primary
        return fallbackKey?.let { getPropertyString(it) }.orEmpty()
    }

    private fun MpvNativeBridge.longOrZero(key: String): Long = getLong(key) ?: 0L

    fun extract(
        bridge: MpvNativeBridge,
        store: PlaybackStore,
        videoDimensions: VideoDimensions,
        durationMs: Long,
        fallbackTitle: String = "",
        fallbackUri: String = "",
        fallbackSize: Long = 0L
    ): MediaInfo {
        val snapshot = store.current
        val diagnostics = store.diagnostics.value
        val backendMode = RenderBackendMode.fromNativeCode(bridge.getActiveRenderBackend())
        val demux = extractDemuxMetrics(bridge)

        return MediaInfo(
            title = snapshot.mediaTitle.ifBlank { fallbackTitle },
            pathOrUri = fallbackUri,
            containerFormat = bridge.str("file-format"),
            fileSize = bridge.getLong("file-size")?.takeIf { it > 0 } ?: fallbackSize,
            durationMs = durationMs,
            videoCodec = bridge.str("video-codec", "video-format"),
            videoResolution = formatDimensions(videoDimensions.width.toLong(), videoDimensions.height.toLong()),
            videoFps = diagnostics.fps.takeIf { it > 0.0 }
                ?: bridge.getDouble("estimated-vf-fps")
                ?: 0.0,
            videoBitrate = bridge.longOrZero("video-bitrate"),
            audioCodec = bridge.str("audio-codec-name", "audio-format"),
            audioChannels = bridge.str("audio-params/channels"),
            audioSampleRate = bridge.longOrZero("audio-params/samplerate"),
            audioBitrate = bridge.longOrZero("audio-bitrate"),
            hwdecCurrent = snapshot.hwdecCurrent,
            droppedFrames = diagnostics.droppedFrames.takeIf { it > 0L }
                ?: bridge.longOrZero("frame-drop-count"),
            audioOutputDriver = bridge.str("current-ao"),
            pixelFormat = bridge.str("video-params/pixelformat"),
            colorSpace = bridge.str("video-params/colormatrix"),
            colorPrimaries = bridge.str("video-params/primaries"),
            currentVo = bridge.str("current-vo"),
            hwPixelFormat = bridge.str("video-params/hw-pixelformat"),
            colorGamma = bridge.str("video-params/gamma"),
            colorLevels = bridge.str("video-params/colorlevels"),
            sigPeak = bridge.getDouble("video-params/sig-peak") ?: 0.0,
            videoOutResolution = formatDimensions(
                bridge.longOrZero("video-out-params/w"),
                bridge.longOrZero("video-out-params/h"),
            ),
            audioFormat = bridge.str("audio-params/format"),
            demuxerName = bridge.str("current-demuxer"),
            libplaceboVersion = if (backendMode == RenderBackendMode.GPU_NEXT) {
                bridge.str("libplacebo-version").trim()
            } else {
                ""
            },
            renderBackend = backendMode.persistedKey,
            videoDemuxFps = demux.videoFps,
            videoDemuxBitrate = demux.videoBitrate,
            audioDemuxBitrate = demux.audioBitrate,
        )
    }
}
