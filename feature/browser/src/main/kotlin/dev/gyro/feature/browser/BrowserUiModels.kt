package dev.gyro.feature.browser

import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.SniffedMediaItem

sealed interface BrowserHlsPickerState {
    val item: SniffedMediaItem

    data class Probing(override val item: SniffedMediaItem) : BrowserHlsPickerState

    data class Ready(
        override val item: SniffedMediaItem,
        val variants: List<HlsResolvedVariant>,
    ) : BrowserHlsPickerState
}

data class BrowserUiState(
    val tabs: List<BrowserTabSummary> = emptyList(),
    val activeTabId: String? = null,
    val addressBarText: String = "",
    val currentUrl: String = "",
    val currentTitle: String = "",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val isDesktopMode: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val sniffedItems: List<SniffedMediaItem> = emptyList(),
    val hlsVariantCounts: Map<String, Int> = emptyMap(),
    val hlsPicker: BrowserHlsPickerState? = null,
    val hasBlobVideo: Boolean = false,
    val userAgentPreset: BrowserUserAgentPreset = BrowserUserAgentPreset.DEFAULT,
    val customUserAgent: String = "",
    val findQuery: String = "",
    val findActiveMatch: Int = 0,
    val findMatchCount: Int = 0,
) {
    /** Explicit Start Page mode derived from the active tab URL. */
    val isStartPage: Boolean
        get() = currentUrl.isBlank()
}

sealed interface BrowserUiEvent {
    data object DownloadQueued : BrowserUiEvent
    data object DownloadLiveNotSupported : BrowserUiEvent
    data class DownloadEncryptionUnsupported(val method: String) : BrowserUiEvent
    data class DownloadFailed(val reason: String? = null) : BrowserUiEvent
    data class BatchDownloadResult(val queued: Int, val skipped: Int) : BrowserUiEvent
    data class BookmarkToggled(val added: Boolean) : BrowserUiEvent
    data class HostBlocked(val host: String) : BrowserUiEvent
    data object DirectDownloadCaptured : BrowserUiEvent
}

internal data class TabUserAgentState(
    val preset: BrowserUserAgentPreset = BrowserUserAgentPreset.DEFAULT,
    val customUserAgent: String = "",
)

internal data class TabRuntimeState(
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val errorMessage: String? = null,
    val lastCommittedUrl: String = "",
    val lastCommittedTitle: String = "",
    val findQuery: String = "",
    val findActiveMatch: Int = 0,
    val findMatchCount: Int = 0,
    val startPageForwardUrl: String? = null,
)

data class BrowserPreferencesState(
    val bottomAddressBar: Boolean = true,
    val immersiveScrollHide: Boolean = false,
    val searchEngine: BrowserSearchEngine = BrowserSearchEngine.GOOGLE,
    val desktopModeByDefault: Boolean = false,
    val restoreSession: Boolean = false,
    val adBlockEnabled: Boolean = true,
    val blockThirdPartyCookies: Boolean = true,
    val blockMixedContent: Boolean = false,
    val autoDarkening: Boolean = false,
    val interceptDirectMedia: Boolean = true,
    val snifferBlockedHosts: Set<String> = emptySet(),
)

internal fun dev.gyro.core.model.UserSettings.toBrowserPreferences(): BrowserPreferencesState =
    BrowserPreferencesState(
        bottomAddressBar = browserBottomAddressBar,
        immersiveScrollHide = browserImmersiveScrollHide,
        searchEngine = BrowserSearchEngine.fromKey(browserSearchEngine),
        desktopModeByDefault = browserDesktopModeByDefault,
        restoreSession = browserRestoreSession,
        adBlockEnabled = browserAdBlockEnabled,
        blockThirdPartyCookies = browserBlockThirdPartyCookies,
        blockMixedContent = browserBlockMixedContent,
        autoDarkening = browserAutoDarkening,
        interceptDirectMedia = browserInterceptDirectMedia,
        snifferBlockedHosts = browserSnifferBlockedHosts,
    )
