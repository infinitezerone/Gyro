package dev.gyro.engine.media

import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.engine.state.PlaybackStore

object MediaInfoExtractor {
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
        val title = snapshot.mediaTitle.ifBlank { fallbackTitle }
        val resStr = if (videoDimensions.width > 0 && videoDimensions.height > 0) {
            "${videoDimensions.width} x ${videoDimensions.height}"
        } else {
            ""
        }
        val format = bridge.getPropertyString("file-format") ?: ""
        val vCodec = bridge.getPropertyString("video-codec") ?: bridge.getPropertyString("video-format") ?: ""
        val vBitrate = bridge.getLong("video-bitrate") ?: 0L
        val aCodec = bridge.getPropertyString("audio-codec-name") ?: bridge.getPropertyString("audio-format") ?: ""
        val aChannels = bridge.getPropertyString("audio-params/channels") ?: ""
        val aSampleRate = bridge.getLong("audio-params/samplerate") ?: 0L
        val aBitrate = bridge.getLong("audio-bitrate") ?: 0L
        val size = bridge.getLong("file-size")?.takeIf { it > 0 } ?: fallbackSize
        val aoDriver = bridge.getPropertyString("current-ao") ?: ""
        val pixFmt = bridge.getPropertyString("video-params/pixelformat") ?: ""
        val cSpace = bridge.getPropertyString("video-params/colormatrix") ?: ""
        val cPrimaries = bridge.getPropertyString("video-params/primaries") ?: ""
        val currentVo = bridge.getPropertyString("current-vo") ?: ""
        val hwPixFmt = bridge.getPropertyString("video-params/hw-pixelformat") ?: ""
        val cGamma = bridge.getPropertyString("video-params/gamma") ?: ""
        val cLevels = bridge.getPropertyString("video-params/colorlevels") ?: ""
        val sigPeak = bridge.getDouble("video-params/sig-peak") ?: 0.0
        val outW = bridge.getLong("video-out-params/w") ?: 0L
        val outH = bridge.getLong("video-out-params/h") ?: 0L
        val videoOutRes = if (outW > 0L && outH > 0L) "$outW x $outH" else ""
        val audioFmt = bridge.getPropertyString("audio-params/format") ?: ""
        val demuxer = bridge.getPropertyString("current-demuxer") ?: ""
        val backendMode = RenderBackendMode.fromNativeCode(bridge.getActiveRenderBackend())
        val backendKey = backendMode.persistedKey
        val placeboVer = if (backendMode == RenderBackendMode.GPU_NEXT) {
            bridge.getPropertyString("libplacebo-version")?.trim().orEmpty()
        } else {
            ""
        }

        return MediaInfo(
            title = title,
            pathOrUri = fallbackUri,
            containerFormat = format,
            fileSize = size,
            durationMs = durationMs,
            videoCodec = vCodec,
            videoResolution = resStr,
            videoFps = diagnostics.fps,
            videoBitrate = vBitrate,
            audioCodec = aCodec,
            audioChannels = aChannels,
            audioSampleRate = aSampleRate,
            audioBitrate = aBitrate,
            hwdecCurrent = snapshot.hwdecCurrent,
            droppedFrames = diagnostics.droppedFrames,
            audioOutputDriver = aoDriver,
            pixelFormat = pixFmt,
            colorSpace = cSpace,
            colorPrimaries = cPrimaries,
            currentVo = currentVo,
            hwPixelFormat = hwPixFmt,
            colorGamma = cGamma,
            colorLevels = cLevels,
            sigPeak = sigPeak,
            videoOutResolution = videoOutRes,
            audioFormat = audioFmt,
            demuxerName = demuxer,
            libplaceboVersion = placeboVer,
            renderBackend = backendKey,
        )
    }
}
