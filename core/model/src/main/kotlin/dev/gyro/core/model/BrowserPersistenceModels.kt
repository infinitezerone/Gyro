package dev.gyro.core.model

/**
 * Persisted bookmark entry for the built-in browser.
 */
data class BrowserBookmark(
    val url: String,
    val title: String,
    val host: String,
    val createdAtMs: Long,
)

/**
 * Serializable snapshot of a single open browser tab.
 */
data class BrowserTabSnapshot(
    val id: String,
    val url: String,
    val title: String,
    val isDesktopMode: Boolean = false,
    val userAgentPreset: String = "DEFAULT",
    val customUserAgent: String = "",
)

/**
 * Serializable snapshot of the browser's open tabs and active selection.
 */
data class BrowserSessionSnapshot(
    val tabs: List<BrowserTabSnapshot> = emptyList(),
    val activeTabId: String? = null,
)
