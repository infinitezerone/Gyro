package dev.gyro.core.model

enum class SniffedMediaKind {
    HLS_PLAYLIST,
    DASH_MANIFEST,
    DIRECT_VIDEO,
    HLS_SEGMENT,
}

enum class SniffedSource {
    INTERCEPT_REQUEST,
    JS_FETCH,
    JS_XHR,
    DOM_VIDEO,
}

/**
 * Raw network or DOM media candidate observed by the built-in browser.
 */
data class RawNetworkResource(
    val url: String,
    val pageUrl: String,
    val pageTitle: String? = null,
    val mimeType: String? = null,
    val contentLengthBytes: Long = -1L,
    val durationMs: Long = -1L,
    val resolutionLabel: String? = null,
    val source: SniffedSource = SniffedSource.INTERCEPT_REQUEST,
    val headers: Map<String, String> = emptyMap(),
    val detectedAtMs: Long = 0L,
    val suggestedFileName: String? = null,
    val posterUrl: String? = null,
)

/**
 * Deduplicated, noise-filtered media item exposed to the browser sniffer sheet.
 */
data class SniffedMediaItem(
    val url: String,
    val title: String,
    val kind: SniffedMediaKind,
    val mimeType: String? = null,
    val contentLengthBytes: Long = -1L,
    val durationMs: Long = -1L,
    val resolutionLabel: String? = null,
    val sourcePageUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val segmentCount: Int = 0,
    val detectedAtMs: Long = 0L,
    val posterUrl: String? = null,
)

/**
 * Lightweight UI snapshot for a browser tab (never holds WebView instances).
 */
data class BrowserTabSummary(
    val id: String,
    val url: String,
    val title: String,
    val isDesktopMode: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val sniffedCount: Int = 0,
)

/**
 * Persisted browsing history entry kept strictly separate from video [PlaybackProgress].
 */
data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val host: String,
    val visitedAtMs: Long,
)
