package dev.gyro.feature.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedSource
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

internal interface BrowserTabCallbacks {
    fun onPageStarted(tabId: String, url: String)
    fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean)
    fun onPageCommitted(tabId: String, url: String, title: String)
    fun onProgressChanged(tabId: String, progress: Int)
    fun onTitleChanged(tabId: String, title: String)
    fun onPageError(tabId: String, url: String, description: String)
    fun onMediaCandidate(tabId: String, resource: RawNetworkResource)
}

internal class ManagedBrowserTab(
    val id: String,
    val webView: WebView,
    val defaultUserAgent: String,
    val defaultUserAgentMetadata: UserAgentMetadata?,
    val documentStartInstalled: Boolean,
    var isDesktopMode: Boolean = false,
) {
    val currentPageUrl = AtomicReference("")
    val currentPageTitle = AtomicReference("")
    val currentUserAgent = AtomicReference(defaultUserAgent)
}

/**
 * Holds live [WebView] instances outside [BrowserViewModel] to prevent Context/View leaks.
 * Keeps background tabs paused without reloading and cleanly destroys removed/disposed tabs.
 */
internal class BrowserTabManager(
    private val context: Context,
    private val callbacks: BrowserTabCallbacks,
) {
    private val tabs = LinkedHashMap<String, ManagedBrowserTab>()
    private var activeTabId: String? = null

    fun getWebView(tabId: String?): WebView? = tabId?.let { tabs[it]?.webView }

    fun activeWebView(): WebView? = getWebView(activeTabId)

    fun hasTab(tabId: String): Boolean = tabs.containsKey(tabId)

    fun tabCount(): Int = tabs.size

    @SuppressLint("SetJavaScriptEnabled")
    fun ensureTab(tabId: String, initialUrl: String?, isDesktopMode: Boolean): WebView {
        tabs[tabId]?.let { return it.webView }
        val webView = createConfiguredWebView()
        val defaultUa = webView.settings.userAgentString.orEmpty()
        val defaultMetadata = BrowserSnifferBridge.readUserAgentMetadata(webView)
        val docStart = BrowserSnifferBridge.installDocumentStartScript(webView)
        val managed = ManagedBrowserTab(
            id = tabId,
            webView = webView,
            defaultUserAgent = defaultUa,
            defaultUserAgentMetadata = defaultMetadata,
            documentStartInstalled = docStart,
            isDesktopMode = isDesktopMode,
        )
        BrowserSnifferBridge.installWebMessageListener(webView) { payload, sourceOrigin, isMainFrame ->
            val topPageUrl = managed.currentPageUrl.get()
            val effectivePageUrl = if (!isMainFrame && isHttpUrl(sourceOrigin)) {
                sourceOrigin.trim().trimEnd('/')
            } else {
                topPageUrl
            }
            val pageTitle = if (isMainFrame) {
                managed.currentPageTitle.get().takeIf { it.isNotBlank() }
            } else {
                null
            }
            val ua = managed.currentUserAgent.get()
            callbacks.onMediaCandidate(
                tabId = tabId,
                resource = RawNetworkResource(
                    url = payload.url,
                    pageUrl = effectivePageUrl,
                    pageTitle = pageTitle,
                    mimeType = payload.mimeType,
                    contentLengthBytes = payload.contentLengthBytes,
                    durationMs = payload.durationMs,
                    resolutionLabel = payload.resolutionLabel,
                    source = payload.source,
                    headers = BrowserSnifferBridge.captureAntiHotlinkHeaders(
                        url = payload.url,
                        pageUrl = topPageUrl,
                        userAgent = ua,
                        sourceOrigin = sourceOrigin,
                        isMainFrame = isMainFrame,
                    ),
                    detectedAtMs = System.currentTimeMillis(),
                ),
            )
        }
        webView.webViewClient = createWebViewClient(managed)
        webView.webChromeClient = createWebChromeClient(managed)
        if (isDesktopMode) {
            BrowserSnifferBridge.applyDesktopMode(webView, true, defaultUa, defaultMetadata)
            managed.currentUserAgent.set(webView.settings.userAgentString.orEmpty())
        }
        tabs[tabId] = managed
        if (!initialUrl.isNullOrBlank()) {
            val normalized = normalizeBrowserInput(initialUrl)
            if (isHttpUrl(normalized)) {
                managed.currentPageUrl.set(normalized)
                webView.loadUrl(normalized)
            }
        }
        return webView
    }

    fun activateTab(tabId: String?): WebView? {
        if (tabId == activeTabId) return activeWebView()
        activeTabId?.let { previousId ->
            tabs[previousId]?.webView?.onPause()
        }
        activeTabId = tabId
        val next = tabId?.let { tabs[it]?.webView }
        next?.onResume()
        return next
    }

    fun onHostPause() {
        activeWebView()?.onPause()
    }

    fun onHostResume() {
        activeWebView()?.onResume()
    }

    fun loadUrl(tabId: String, rawInput: String): String {
        val normalized = normalizeBrowserInput(rawInput)
        if (normalized.isEmpty()) return ""
        val managed = tabs[tabId] ?: return normalized
        managed.currentPageUrl.set(normalized)
        managed.webView.loadUrl(normalized)
        return normalized
    }

    fun reload(tabId: String) {
        tabs[tabId]?.webView?.reload()
    }

    fun stopLoading(tabId: String) {
        tabs[tabId]?.webView?.stopLoading()
    }

    fun goHome(tabId: String) {
        val managed = tabs[tabId] ?: return
        managed.currentPageUrl.set("")
        managed.currentPageTitle.set("")
        managed.webView.stopLoading()
        managed.webView.loadUrl("about:blank")
    }

    fun goBack(tabId: String): Boolean {
        val wv = tabs[tabId]?.webView ?: return false
        return if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    fun goForward(tabId: String): Boolean {
        val wv = tabs[tabId]?.webView ?: return false
        return if (wv.canGoForward()) {
            wv.goForward()
            true
        } else {
            false
        }
    }

    fun setDesktopMode(tabId: String, enabled: Boolean) {
        val managed = tabs[tabId] ?: return
        if (managed.isDesktopMode == enabled) return
        managed.isDesktopMode = enabled
        BrowserSnifferBridge.applyDesktopMode(
            webView = managed.webView,
            enabled = enabled,
            defaultUserAgent = managed.defaultUserAgent,
            defaultMetadata = managed.defaultUserAgentMetadata,
        )
        managed.currentUserAgent.set(managed.webView.settings.userAgentString.orEmpty())
        val current = managed.webView.url
        if (!current.isNullOrBlank() && isHttpUrl(current)) {
            managed.webView.reload()
        }
    }

    fun closeTab(tabId: String) {
        val removed = tabs.remove(tabId) ?: return
        if (activeTabId == tabId) {
            activeTabId = null
        }
        destroyWebView(removed.webView)
    }

    fun disposeAll() {
        val all = tabs.values.toList()
        tabs.clear()
        activeTabId = null
        all.forEach { destroyWebView(it.webView) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(): WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
        }
        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)
        } catch (_: Exception) {
            // Safe fallback on stripped WebView environments.
        }
    }

    private fun createWebViewClient(managed: ManagedBrowserTab): WebViewClient =
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                return !isHttpUrl(url)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val safeUrl = url.orEmpty()
                if (isBlankUrl(safeUrl)) return
                managed.currentPageUrl.set(safeUrl)
                callbacks.onPageStarted(managed.id, safeUrl)
                if (!managed.documentStartInstalled && view != null) {
                    BrowserSnifferBridge.injectFallbackScript(view)
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (isHttpUrl(safeUrl)) {
                    managed.currentPageUrl.set(safeUrl)
                    val title = view?.title.orEmpty().ifBlank { managed.currentPageTitle.get() }
                    callbacks.onPageCommitted(managed.id, safeUrl, title)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (isBlankUrl(safeUrl)) return
                val title = view?.title.orEmpty().ifBlank { managed.currentPageTitle.get() }
                val safeTitle = title.takeUnless(::isBlankUrl).orEmpty()
                managed.currentPageUrl.set(safeUrl)
                managed.currentPageTitle.set(safeTitle)
                if (!managed.documentStartInstalled && view != null) {
                    BrowserSnifferBridge.injectFallbackScript(view)
                }
                callbacks.onPageFinished(
                    tabId = managed.id,
                    url = safeUrl,
                    title = safeTitle,
                    canGoBack = view?.canGoBack() == true,
                    canGoForward = view?.canGoForward() == true,
                )
                if (isHttpUrl(safeUrl)) {
                    callbacks.onPageCommitted(managed.id, safeUrl, safeTitle)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                val failedUrl = request.url?.toString().orEmpty()
                if (failedUrl.isBlank() || isBlankUrl(failedUrl)) return
                callbacks.onPageError(
                    tabId = managed.id,
                    url = failedUrl,
                    description = error?.description?.toString().orEmpty(),
                )
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString().orEmpty()
                if (!isHttpUrl(reqUrl)) return null
                val pageUrl = managed.currentPageUrl.get()
                val probe = RawNetworkResource(
                    url = reqUrl,
                    pageUrl = pageUrl,
                    source = SniffedSource.INTERCEPT_REQUEST,
                )
                if (MediaSnifferAccumulator.classify(probe) == null) return null

                val pageTitle = managed.currentPageTitle.get().takeIf { it.isNotBlank() }
                val ua = managed.currentUserAgent.get()
                val antiHotlink = BrowserSnifferBridge.captureAntiHotlinkHeaders(reqUrl, pageUrl, ua)
                // Keep real request headers (e.g. iframe Referer/Origin/Cookie/UA) and only fill missing ones.
                val mergedHeaders = mergeRequestHeadersCaseInsensitive(
                    existing = antiHotlink,
                    overrides = request?.requestHeaders.orEmpty(),
                )
                callbacks.onMediaCandidate(
                    tabId = managed.id,
                    resource = probe.copy(
                        pageTitle = pageTitle,
                        headers = mergedHeaders,
                        detectedAtMs = System.currentTimeMillis(),
                    ),
                )
                return null
            }
        }

    private fun createWebChromeClient(managed: ManagedBrowserTab): WebChromeClient =
        object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                callbacks.onProgressChanged(managed.id, newProgress.coerceIn(0, 100))
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val safeTitle = title.orEmpty().trim()
                if (safeTitle.isNotEmpty() && !isBlankUrl(safeTitle)) {
                    managed.currentPageTitle.set(safeTitle)
                    callbacks.onTitleChanged(managed.id, safeTitle)
                }
            }
        }

    private fun destroyWebView(webView: WebView) {
        try {
            webView.stopLoading()
            BrowserSnifferBridge.removeWebMessageListener(webView)
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.removeAllViews()
            webView.destroy()
        } catch (_: Exception) {
            // Best-effort cleanup during teardown.
        }
    }

    companion object {
        const val MAX_TABS = 8
    }
}

internal fun mergeRequestHeadersCaseInsensitive(
    existing: Map<String, String>?,
    overrides: Map<String, String>,
): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    val keysByLower = HashMap<String, String>()

    fun putHeader(rawKey: String, rawValue: String) {
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return
        val lower = key.lowercase(Locale.ROOT)
        keysByLower[lower]?.let { previousKey ->
            if (previousKey != key) result.remove(previousKey)
        }
        keysByLower[lower] = key
        result[key] = value
    }

    existing?.forEach { (k, v) -> putHeader(k, v) }
    overrides.forEach { (k, v) -> putHeader(k, v) }
    return result
}
