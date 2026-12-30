package dev.gyro.feature.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebViewFeature
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedSource
import dev.gyro.core.ui.component.browser.BrowserFaviconCache
import java.io.ByteArrayInputStream
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val BACK_REDIRECT_GUARD_MS = 2_000L

internal interface BrowserTabCallbacks {
    fun onPageStarted(tabId: String, url: String)
    fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean)
    fun onPageCommitted(tabId: String, url: String, title: String)
    fun onProgressChanged(tabId: String, progress: Int)
    fun onTitleChanged(tabId: String, title: String)
    fun onPageError(tabId: String, url: String, description: String)
    fun onMediaCandidate(tabId: String, resource: RawNetworkResource)
    fun onBlobVideoDetected(tabId: String) {}
    fun onSpaRouteChanged(tabId: String, newUrl: String) {}
    fun onFindResult(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int, isDoneCounting: Boolean) {}
    fun onChromeHiddenChanged(tabId: String, hidden: Boolean) {}
    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {}
    fun onHideCustomView() {}
}

internal class ManagedBrowserTab(
    val id: String,
    val webView: WebView,
    val defaultUserAgent: String,
    val defaultUserAgentMetadata: UserAgentMetadata?,
    val documentStartInstalled: Boolean,
    var userAgentPreset: BrowserUserAgentPreset = BrowserUserAgentPreset.DEFAULT,
    var customUserAgent: String = "",
) {
    val currentPageUrl = AtomicReference("")
    val currentPageTitle = AtomicReference("")
    val currentUserAgent = AtomicReference(defaultUserAgent)
    var chromeHidden = false
    var pendingClearHistory = false
    var lastBackFromUrl = ""
    var lastBackAtMs = 0L
    var isDesktopMode: Boolean
        get() = userAgentPreset != BrowserUserAgentPreset.DEFAULT
        set(value) {
            userAgentPreset = if (value) BrowserUserAgentPreset.DESKTOP_CHROME else BrowserUserAgentPreset.DEFAULT
        }
}

/**
 * Holds live [WebView] instances outside [BrowserViewModel] to prevent Context/View leaks.
 * Keeps background tabs paused without reloading and cleanly destroys removed/disposed tabs.
 */
internal class BrowserTabManager(
    context: Context,
    initialAdBlockEnabled: Boolean = true,
    initialBlockThirdPartyCookies: Boolean = true,
) {
    private val appContext: Context = context.applicationContext
    private val contextWrapper = MutableContextWrapper(appContext)
    private var callbacks: BrowserTabCallbacks? = null
    private val tabs = LinkedHashMap<String, ManagedBrowserTab>()
    private var activeTabId: String? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var disposed = false

    @Volatile
    private var adBlockEnabled: Boolean = initialAdBlockEnabled

    @Volatile
    private var blockThirdPartyCookies: Boolean = initialBlockThirdPartyCookies

    init {
        acquireServiceWorkerInterceptor(this)
    }

    fun attachHost(hostContext: Context, callbacks: BrowserTabCallbacks) {
        contextWrapper.baseContext = hostContext
        this.callbacks = callbacks
        onHostResume()
    }

    fun updatePrivacySettings(
        adBlockEnabled: Boolean,
        blockThirdPartyCookies: Boolean,
    ) {
        this.adBlockEnabled = adBlockEnabled
        val cookieChanged = this.blockThirdPartyCookies != blockThirdPartyCookies
        this.blockThirdPartyCookies = blockThirdPartyCookies
        if (cookieChanged) {
            runCatching {
                val cookieManager = CookieManager.getInstance()
                tabs.values.forEach { managed ->
                    cookieManager.setAcceptThirdPartyCookies(managed.webView, !blockThirdPartyCookies)
                }
            }
        }
    }

    fun detachHost() {
        hideCustomView()
        onHostPause()
        callbacks = null
        contextWrapper.baseContext = appContext
    }

    fun getWebView(tabId: String?): WebView? = tabId?.let { tabs[it]?.webView }

    fun activeWebView(): WebView? = getWebView(activeTabId)

    fun hasTab(tabId: String): Boolean = tabs.containsKey(tabId)

    fun tabCount(): Int = tabs.size

    fun canScrollUp(tabId: String?): Boolean = getWebView(tabId)?.canScrollVertically(-1) == true

    @SuppressLint("SetJavaScriptEnabled")
    fun ensureTab(
        tabId: String,
        initialUrl: String?,
        isDesktopMode: Boolean,
        userAgentPreset: BrowserUserAgentPreset = if (isDesktopMode) {
            BrowserUserAgentPreset.DESKTOP_CHROME
        } else {
            BrowserUserAgentPreset.DEFAULT
        },
        customUserAgent: String = "",
    ): WebView {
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
            userAgentPreset = userAgentPreset,
            customUserAgent = customUserAgent,
        )
        webView.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            callbacks?.onFindResult(managed.id, activeMatchOrdinal, numberOfMatches, isDoneCounting)
        }
        attachScrollListener(managed)
        BrowserSnifferBridge.installWebMessageListener(webView) { payload, sourceOrigin, isMainFrame ->
            if (payload.isRouteChanged) {
                if (isMainFrame && isHttpUrl(payload.url)) {
                    if (isShowingStartPage(managed)) return@installWebMessageListener
                    managed.currentPageUrl.set(payload.url)
                    callbacks?.onSpaRouteChanged(tabId, payload.url)
                }
                return@installWebMessageListener
            }
            if (payload.isBlobHint) {
                callbacks?.onBlobVideoDetected(tabId)
                return@installWebMessageListener
            }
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
            callbacks?.onMediaCandidate(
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
                    suggestedFileName = payload.suggestedFileName,
                ),
            )
        }
        webView.webViewClient = createWebViewClient(managed)
        webView.webChromeClient = createWebChromeClient(managed)
        if (userAgentPreset != BrowserUserAgentPreset.DEFAULT) {
            BrowserSnifferBridge.applyUserAgent(
                webView = webView,
                preset = userAgentPreset,
                customUserAgent = customUserAgent,
                defaultUserAgent = defaultUa,
                defaultMetadata = defaultMetadata,
            )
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

    @SuppressLint("ClickableViewAccessibility")
    private fun attachScrollListener(managed: ManagedBrowserTab) {
        val touchSlop = ViewConfiguration.get(managed.webView.context).scaledTouchSlop.toFloat()
        var downX = 0f
        var downY = 0f
        var lastY = 0f
        var accumDy = 0f
        var verticalDragging = false

        managed.webView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    lastY = event.rawY
                    accumDy = 0f
                    verticalDragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!verticalDragging) {
                        val dx = abs(event.rawX - downX)
                        val dy = abs(event.rawY - downY)
                        if (dy > touchSlop && dy > dx) {
                            verticalDragging = true
                            lastY = event.rawY
                        }
                    }
                    if (verticalDragging) {
                        val stepY = lastY - event.rawY
                        lastY = event.rawY
                        accumDy = if ((stepY > 0f) != (accumDy > 0f)) stepY else accumDy + stepY
                        updateChromeHiddenFromDrag(managed, accumDy, touchSlop) { accumDy = 0f }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    verticalDragging = false
                    accumDy = 0f
                }
            }
            false
        }
        managed.webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (scrollY <= 0 && managed.chromeHidden) {
                managed.chromeHidden = false
                callbacks?.onChromeHiddenChanged(managed.id, false)
            }
        }
    }

    private inline fun updateChromeHiddenFromDrag(
        managed: ManagedBrowserTab,
        accumDy: Float,
        touchSlop: Float,
        onTriggered: () -> Unit,
    ) {
        val triggerDistance = touchSlop * 2f
        if (!managed.chromeHidden && accumDy > triggerDistance) {
            managed.chromeHidden = true
            onTriggered()
            callbacks?.onChromeHiddenChanged(managed.id, true)
        } else if (managed.chromeHidden && accumDy < -triggerDistance) {
            managed.chromeHidden = false
            onTriggered()
            callbacks?.onChromeHiddenChanged(managed.id, false)
        }
    }

    fun activateTab(tabId: String?): WebView? {
        setActiveServiceWorkerManager(this)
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

    fun loadUrl(
        tabId: String,
        rawInput: String,
        searchEngine: BrowserSearchEngine = BrowserSearchEngine.GOOGLE,
    ): String {
        val normalized = normalizeBrowserInput(rawInput, searchEngine)
        if (normalized.isEmpty()) return ""
        val managed = tabs[tabId] ?: return normalized
        managed.chromeHidden = false
        managed.pendingClearHistory = false
        managed.lastBackFromUrl = ""
        managed.lastBackAtMs = 0L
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
        managed.chromeHidden = false
        managed.pendingClearHistory = true
        managed.lastBackFromUrl = ""
        managed.lastBackAtMs = 0L
        managed.currentPageUrl.set("")
        managed.currentPageTitle.set("")
        managed.webView.stopLoading()
        managed.webView.loadUrl("about:blank")
        managed.webView.clearHistory()
    }

    fun goBack(tabId: String): Boolean {
        val managed = tabs[tabId] ?: return false
        val wv = managed.webView
        val list = wv.copyBackForwardList()
        val currentIndex = list.currentIndex
        if (currentIndex <= 0) return false

        val currentUrl = list.getItemAtIndex(currentIndex)?.url.orEmpty()
        var targetIndex = findPreviousNonBlankIndex(list, currentIndex - 1, currentUrl)
        val now = SystemClock.uptimeMillis()
        if (targetIndex >= 0 &&
            currentUrl.isNotBlank() &&
            currentUrl == managed.lastBackFromUrl &&
            now - managed.lastBackAtMs < BACK_REDIRECT_GUARD_MS
        ) {
            targetIndex = findPreviousNonBlankIndex(list, targetIndex - 1, currentUrl)
        }
        if (targetIndex < 0) return false
        managed.lastBackFromUrl = currentUrl
        managed.lastBackAtMs = now
        wv.goBackOrForward(targetIndex - currentIndex)
        return true
    }

    private fun findPreviousNonBlankIndex(
        list: android.webkit.WebBackForwardList,
        startIndex: Int,
        currentUrl: String,
    ): Int {
        for (i in startIndex downTo 0) {
            val candidate = list.getItemAtIndex(i)?.url.orEmpty()
            if (!isBlankUrl(candidate) && candidate != currentUrl) {
                return i
            }
        }
        return -1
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
        setUserAgent(
            tabId = tabId,
            preset = if (enabled) BrowserUserAgentPreset.DESKTOP_CHROME else BrowserUserAgentPreset.DEFAULT,
            customUserAgent = "",
        )
    }

    fun setUserAgent(
        tabId: String,
        preset: BrowserUserAgentPreset,
        customUserAgent: String = "",
    ) {
        val managed = tabs[tabId] ?: return
        val cleanCustom = customUserAgent.trim()
        if (managed.userAgentPreset == preset && managed.customUserAgent == cleanCustom) return
        managed.userAgentPreset = preset
        managed.customUserAgent = cleanCustom
        BrowserSnifferBridge.applyUserAgent(
            webView = managed.webView,
            preset = preset,
            customUserAgent = cleanCustom,
            defaultUserAgent = managed.defaultUserAgent,
            defaultMetadata = managed.defaultUserAgentMetadata,
        )
        managed.currentUserAgent.set(managed.webView.settings.userAgentString.orEmpty())
        val current = managed.webView.url
        if (!current.isNullOrBlank() && isHttpUrl(current)) {
            managed.webView.reload()
        }
    }

    fun findInPage(tabId: String, query: String) {
        val wv = tabs[tabId]?.webView ?: return
        if (query.isEmpty()) {
            wv.clearMatches()
        } else {
            wv.findAllAsync(query)
        }
    }

    fun findNext(tabId: String, forward: Boolean) {
        tabs[tabId]?.webView?.findNext(forward)
    }

    fun clearFind(tabId: String) {
        tabs[tabId]?.webView?.clearMatches()
    }

    fun clearAllSiteData(onDone: (() -> Unit)? = null) {
        runCatching { WebStorage.getInstance().deleteAllData() }
        tabs.values.forEach { managed ->
            runCatching { managed.webView.clearCache(true) }
        }
        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies {
                runCatching { cookieManager.flush() }
                onDone?.invoke()
            }
        } catch (_: Exception) {
            onDone?.invoke()
        }
    }

    fun hideCustomView() {
        val cb = customViewCallback ?: return
        customViewCallback = null
        runCatching { cb.onCustomViewHidden() }
        callbacks?.onHideCustomView()
    }

    fun closeTab(tabId: String) {
        val removed = tabs.remove(tabId) ?: return
        if (activeTabId == tabId) {
            hideCustomView()
            activeTabId = null
        }
        destroyWebView(removed.webView)
    }

    fun disposeAll() {
        hideCustomView()
        val all = tabs.values.toList()
        tabs.clear()
        activeTabId = null
        all.forEach { destroyWebView(it.webView) }
        if (!disposed) {
            disposed = true
            releaseServiceWorkerInterceptor(this)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(): WebView = WebView(contextWrapper).apply {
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
            cookieManager.setAcceptThirdPartyCookies(this, !blockThirdPartyCookies)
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
                if (isBlankUrl(safeUrl) || isShowingStartPage(managed)) return
                managed.currentPageUrl.set(safeUrl)
                callbacks?.onPageStarted(managed.id, safeUrl)
                if (!managed.documentStartInstalled && view != null) {
                    BrowserSnifferBridge.injectFallbackScript(view)
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (isHttpUrl(safeUrl) && !isShowingStartPage(managed)) {
                    managed.currentPageUrl.set(safeUrl)
                    val title = view?.title.orEmpty().ifBlank { managed.currentPageTitle.get() }
                    callbacks?.onPageCommitted(managed.id, safeUrl, title)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (isBlankUrl(safeUrl)) {
                    if (managed.pendingClearHistory) {
                        managed.pendingClearHistory = false
                        view?.clearHistory()
                    }
                    return
                }
                if (isShowingStartPage(managed)) return
                val title = view?.title.orEmpty().ifBlank { managed.currentPageTitle.get() }
                val safeTitle = title.takeUnless(::isBlankUrl).orEmpty()
                managed.currentPageUrl.set(safeUrl)
                managed.currentPageTitle.set(safeTitle)
                if (!managed.documentStartInstalled && view != null) {
                    BrowserSnifferBridge.injectFallbackScript(view)
                }
                callbacks?.onPageFinished(
                    tabId = managed.id,
                    url = safeUrl,
                    title = safeTitle,
                    canGoBack = view?.canGoBack() == true,
                    canGoForward = view?.canGoForward() == true,
                )
                if (isHttpUrl(safeUrl)) {
                    callbacks?.onPageCommitted(managed.id, safeUrl, safeTitle)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                val failedUrl = request.url?.toString().orEmpty()
                if (failedUrl.isBlank() || isBlankUrl(failedUrl) || isShowingStartPage(managed)) return
                callbacks?.onPageError(
                    tabId = managed.id,
                    url = failedUrl,
                    description = error?.description?.toString().orEmpty(),
                )
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                if (shouldBlockRequest(request)) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                interceptMediaRequest(managed, request)
                return null
            }
        }

    private fun shouldBlockRequest(request: WebResourceRequest?): Boolean {
        if (!adBlockEnabled || request?.isForMainFrame != false) return false
        val reqUrl = request.url?.toString().orEmpty()
        if (!isHttpUrl(reqUrl)) return false
        return MediaSnifferAccumulator.isKnownAdHost(reqUrl)
    }

    private fun interceptActiveMediaRequest(request: WebResourceRequest?): WebResourceResponse? {
        if (shouldBlockRequest(request)) {
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
        val referer = request?.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            .orEmpty()
        val refererOrigin = extractUrlOrigin(referer)
        if (refererOrigin.isEmpty()) return null
        // Only route ServiceWorker requests to a tab whose page origin matches Referer,
        // avoiding foreign-tab attribution or leaking another tab's Referer/pageUrl.
        val target = tabs.values.firstOrNull { managed ->
            extractUrlOrigin(managed.currentPageUrl.get()) == refererOrigin
        } ?: return null
        interceptMediaRequest(target, request)
        return null
    }

    private fun extractUrlOrigin(rawUrl: String): String {
        val clean = rawUrl.trim()
        if (!isHttpUrl(clean)) return ""
        return runCatching {
            val uri = java.net.URI(clean)
            val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (scheme.isEmpty() || host.isEmpty()) return@runCatching ""
            val port = uri.port
            val isDefault = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
            val portPart = if (port > 0 && !isDefault) ":$port" else ""
            "$scheme://$host$portPart"
        }.getOrDefault("")
    }

    private fun interceptMediaRequest(
        managed: ManagedBrowserTab,
        request: WebResourceRequest?,
    ) {
        val reqUrl = request?.url?.toString().orEmpty()
        if (!isHttpUrl(reqUrl)) return
        val pageUrl = managed.currentPageUrl.get()
        val reqHeaders = request?.requestHeaders
        val acceptMime = reqHeaders?.entries
            ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value
            ?.let(BrowserSnifferBridge::extractAcceptFallbackMime)
        val probe = RawNetworkResource(
            url = reqUrl,
            pageUrl = pageUrl,
            mimeType = acceptMime,
            source = SniffedSource.INTERCEPT_REQUEST,
        )
        if (MediaSnifferAccumulator.classify(probe) == null) return

        val pageTitle = managed.currentPageTitle.get().takeIf { it.isNotBlank() }
        val ua = managed.currentUserAgent.get()
        val antiHotlink = BrowserSnifferBridge.captureAntiHotlinkHeaders(reqUrl, pageUrl, ua)
        // Keep real request headers (e.g. iframe Referer/Origin/Cookie/UA) and only fill missing ones.
        val mergedHeaders = mergeRequestHeadersCaseInsensitive(
            existing = antiHotlink,
            overrides = reqHeaders.orEmpty(),
        )
        callbacks?.onMediaCandidate(
            tabId = managed.id,
            resource = probe.copy(
                pageTitle = pageTitle,
                headers = mergedHeaders,
                detectedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun isShowingStartPage(managed: ManagedBrowserTab): Boolean =
        managed.pendingClearHistory || managed.currentPageUrl.get().isEmpty()

    private fun createWebChromeClient(managed: ManagedBrowserTab): WebChromeClient =
        object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (isShowingStartPage(managed)) return
                callbacks?.onProgressChanged(managed.id, newProgress.coerceIn(0, 100))
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (isShowingStartPage(managed)) return
                val safeTitle = title.orEmpty().trim()
                if (safeTitle.isNotEmpty() && !isBlankUrl(safeTitle)) {
                    managed.currentPageTitle.set(safeTitle)
                    callbacks?.onTitleChanged(managed.id, safeTitle)
                }
            }

            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                val host = extractHost(managed.currentPageUrl.get())
                if (host.isNotEmpty() && icon != null) {
                    BrowserFaviconCache.saveAsync(appContext, host, icon)
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || callback == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customViewCallback?.let { previous ->
                    runCatching { previous.onCustomViewHidden() }
                }
                customViewCallback = callback
                callbacks?.onShowCustomView(view, callback)
            }

            override fun onHideCustomView() {
                customViewCallback = null
                callbacks?.onHideCustomView()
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
        private val swLock = Any()
        private var swRefCount = 0
        private var activeSwManager: WeakReference<BrowserTabManager>? = null

        private fun acquireServiceWorkerInterceptor(manager: BrowserTabManager) {
            synchronized(swLock) {
                activeSwManager = WeakReference(manager)
                swRefCount += 1
                if (swRefCount == 1) {
                    runCatching {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
                            ServiceWorkerController.getInstance().setServiceWorkerClient(
                                object : ServiceWorkerClient() {
                                    override fun shouldInterceptRequest(
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val current = synchronized(swLock) { activeSwManager?.get() }
                                        return current?.interceptActiveMediaRequest(request)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        private fun setActiveServiceWorkerManager(manager: BrowserTabManager) {
            synchronized(swLock) {
                activeSwManager = WeakReference(manager)
            }
        }

        private fun releaseServiceWorkerInterceptor(manager: BrowserTabManager) {
            synchronized(swLock) {
                if (activeSwManager?.get() === manager) {
                    activeSwManager = null
                }
                swRefCount = (swRefCount - 1).coerceAtLeast(0)
                if (swRefCount == 0) {
                    runCatching {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
                            ServiceWorkerController.getInstance().setServiceWorkerClient(null)
                        }
                    }
                }
            }
        }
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
