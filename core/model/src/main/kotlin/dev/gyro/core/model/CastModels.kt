package dev.gyro.core.model

/**
 * Discovered DLNA/UPnP MediaRenderer device on the local network.
 */
data class CastDevice(
    val id: String,
    val name: String,
    val host: String,
    val locationUrl: String,
    val avTransportControlUrl: String,
    val renderingControlUrl: String? = null,
    val connectionManagerControlUrl: String? = null,
    val modelName: String = "",
    val manufacturer: String = "",
)

/**
 * One `protocolInfo` entry reported by a receiver's `ConnectionManager:GetProtocolInfo` response.
 *
 * For example, `http-get:*:video/mp4:*` yields protocol `http-get`, network `*`, and
 * contentFormat `video/mp4`.
 */
data class DlnaProtocolInfo(
    val protocol: String,
    val network: String,
    val contentFormat: String,
    val additionalInfo: String = "",
) {
    /** MIME type without optional parameters, e.g. `video/mp4`. */
    val mimeType: String
        get() = contentFormat.substringBefore(';').trim()
}

/**
 * Transport playback state reported by a remote DLNA AVTransport renderer.
 */
enum class CastTransportState {
    IDLE,
    TRANSITIONING,
    PLAYING,
    PAUSED,
    STOPPED,
    NO_MEDIA,
}

/**
 * Closed algebraic state machine for an active or pending cast session.
 */
sealed interface CastSessionState {
    data object Disconnected : CastSessionState

    data class Connecting(
        val device: CastDevice,
        val mediaTitle: String,
    ) : CastSessionState

    data class Connected(
        val device: CastDevice,
        val mediaTitle: String,
        val mediaUri: String,
        val transportState: CastTransportState = CastTransportState.TRANSITIONING,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val volume: Int = -1,
        val isMuted: Boolean = false,
        /** Formats advertised by the renderer; populated asynchronously after connecting. */
        val sinkProtocolInfo: List<DlnaProtocolInfo> = emptyList(),
    ) : CastSessionState

    data class Error(
        val device: CastDevice?,
        val message: String,
    ) : CastSessionState
}

/**
 * Position & duration snapshot returned by `AVTransport:GetPositionInfo`.
 */
data class CastPositionInfo(
    val positionMs: Long,
    val durationMs: Long,
)

/**
 * Resolved LAN-reachable playback target ready to be sent to a cast renderer.
 */
data class CastMediaTarget(
    val url: String,
    val mimeType: String,
    val title: String,
    val isProxied: Boolean,
    val subtitleUrl: String? = null,
    val subtitleMimeType: String? = null,
)

/**
 * Resolves any app media URI (`content://`, `file://`, `gyrosmb://`, `gyrodav://`,
 * `gyroopenlist://`, or `http(s)://`) into a LAN-reachable [CastMediaTarget] for a TV renderer.
 */
interface CastMediaResolver {
    suspend fun resolveForCast(
        uri: String,
        title: String?,
        httpHeaders: Map<String, String>,
    ): CastMediaTarget = resolveForCast(uri, title, httpHeaders, null)

    suspend fun resolveForCast(
        uri: String,
        title: String?,
        httpHeaders: Map<String, String>,
        subtitlePath: String?,
    ): CastMediaTarget
}
