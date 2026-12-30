package dev.gyro.feature.browser

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaKind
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
    fun onHistoryUpdated(tabId: String, url: String, canGoBack: Boolean, canGoForward: Boolean) {}
    fun onProgressChanged(tabId: String, progress: Int)
    fun onTitleChanged(tabId: String, title: String)
    fun onPageError(tabId: String, url: String, description: String)
    fun onSslError(tabId: String, url: String) {}
    fun onRenderProcessGone(tabId: String, url: String, didCrash: Boolean) {}
    fun onDirectDownload(
        tabId: String,
        resource: RawNetworkResource,
    ) {}
    fun onOpenNewTabRequested(url: String) {}
    fun onMediaCandidate(tabId: String, resource: RawNetworkResource)
    fun onPagePosterDetected(tabId: String, pageUrl: String, posterUrl: String) {}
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
    val currentPagePosterUrl = AtomicReference("")
    val currentUserAgent = AtomicReference(defaultUserAgent)
    /** Monotonically incremented on every loadUrl/goHome so stale callbacks are discarded. */
    @Volatile
    var navigationEpoch: Long = 0L
    var chromeHidden = false
    var lastUsedOrder = 0L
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
    private val stateStorage = BrowserTabStateStorage(appContext)
    private var callbacks: BrowserTabCallbacks? = null
    private val tabs = LinkedHashMap<String, ManagedBrowserTab>()
    private val hibernatedTabIds = HashSet<String>()
    private val pendingPopupViews = LinkedHashSet<WebView>()
    private var lruCounter = 0L
    private var activeTabId: String? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var disposed = false

    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Suppress("DEPRECATION")
        override fun onTrimMemory(level: Int) {
            // Explicit match avoids Android's constant ordering pitfall where
            // TRIM_MEMORY_RUNNING_CRITICAL (15) < TRIM_MEMORY_UI_HIDDEN (20) < BACKGROUND (40).
            when (level) {
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                ComponentCallbacks2.TRIM_MEMORY_COMPLETE ->
                    hibernateBackgroundTabs(keepMaxBackground = 0)
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                ComponentCallbacks2.TRIM_MEMORY_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ->
                    hibernateBackgroundTabs(keepMaxBackground = 1)
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ->
                    if (isMemoryTight()) hibernateOldestBackgroundTab()
                else -> Unit
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() {
            hibernateBackgroundTabs(keepMaxBackground = 0)
        }
    }

    @Volatile
    private var adBlockEnabled: Boolean = initialAdBlockEnabled

    @Volatile
    private var blockThirdPartyCookies: Boolean = initialBlockThirdPartyCookies

    @Volatile
    private var persistHistoryStates: Boolean = false

    @Volatile
    private var blockMixedContent: Boolean = false

    @Volatile
    private var autoDarkening: Boolean = false

    @Volatile
    private var interceptDirectMedia: Boolean = true

    init {
        acquireServiceWorkerInterceptor(this)
        runCatching { appContext.registerComponentCallbacks(memoryCallbacks) }
    }

    fun attachHost(hostContext: Context, callbacks: BrowserTabCallbacks) {
        contextWrapper.baseContext = hostContext
        this.callbacks = callbacks
        onHostResume()
    }

    fun updatePrivacySettings(
        adBlockEnabled: Boolean,
        blockThirdPartyCookies: Boolean,
        restoreSession: Boolean = persistHistoryStates,
        blockMixedContent: Boolean = this.blockMixedContent,
        autoDarkening: Boolean = this.autoDarkening,
        interceptDirectMedia: Boolean = this.interceptDirectMedia,
    ) {
        this.adBlockEnabled = adBlockEnabled
        this.interceptDirectMedia = interceptDirectMedia
        val restoreChanged = this.persistHistoryStates != restoreSession
        this.persistHistoryStates = restoreSession
        if (restoreChanged && !restoreSession) {
            stateStorage.clearAll()
        }
        val mixedChanged = this.blockMixedContent != blockMixedContent
        this.blockMixedContent = blockMixedContent
        val darkChanged = this.autoDarkening != autoDarkening
        this.autoDarkening = autoDarkening
        if (mixedChanged || darkChanged) {
            tabs.values.forEach { managed -> applyWebViewSecuritySettings(managed.webView.settings) }
        }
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
        tabs[tabId]?.let { existing ->
            existing.lastUsedOrder = ++lruCounter
            return existing.webView
        }
        if (isMemoryTight()) {
            hibernateOldestBackgroundTab()
        }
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
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            handleDirectDownload(managed, url, userAgent, contentDisposition, mimeType, contentLength)
        }
        attachScrollListener(managed)
        installSnifferListener(managed)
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
        managed.lastUsedOrder = ++lruCounter
        tabs[tabId] = managed
        restoreOrLoadInitialUrl(managed, initialUrl)
        return webView
    }

    private fun restoreOrLoadInitialUrl(managed: ManagedBrowserTab, initialUrl: String?) {
        if (initialUrl.isNullOrBlank()) return
        val normalized = normalizeBrowserInput(initialUrl)
        if (!isHttpUrl(normalized)) return
        managed.navigationEpoch += 1L
        managed.currentPageUrl.set(normalized)
        val shouldRestore = persistHistoryStates || hibernatedTabIds.remove(managed.id)
        val restored = shouldRestore && stateStorage.restoreWebViewState(managed.id, managed.webView)
        if (restored) {
            val restoredUrl = managed.webView.url?.takeUnless(::isBlankUrl) ?: normalized
            managed.currentPageUrl.set(restoredUrl)
            callbacks?.onHistoryUpdated(
                tabId = managed.id,
                url = restoredUrl,
                canGoBack = managed.webView.canGoBack(),
                canGoForward = managed.webView.canGoForward(),
            )
        } else {
            managed.webView.loadUrl(normalized)
        }
    }

    private fun installSnifferListener(managed: ManagedBrowserTab) {
        val tabId = managed.id
        BrowserSnifferBridge.installWebMessageListener(managed.webView) { payload, sourceOrigin, isMainFrame ->
            if (payload.isRouteChanged) {
                if (isMainFrame && isHttpUrl(payload.url)) {
                    if (isStaleCallback(managed)) return@installWebMessageListener
                    managed.currentPageUrl.set(payload.url)
                    managed.currentPagePosterUrl.set("")
                    callbacks?.onSpaRouteChanged(tabId, payload.url)
                }
                return@installWebMessageListener
            }
            if (payload.isPagePoster) {
                if (isMainFrame && !isStaleCallback(managed)) {
                    val cleanPoster = payload.posterUrl?.trim().orEmpty()
                    if (isHttpUrl(cleanPoster)) {
                        managed.currentPagePosterUrl.set(cleanPoster)
                        callbacks?.onPagePosterDetected(tabId, managed.currentPageUrl.get(), cleanPoster)
                    }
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
            val pagePoster = payload.posterUrl?.takeIf { it.isNotBlank() }
                ?: managed.currentPagePosterUrl.get().takeIf { it.isNotBlank() }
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
                    posterUrl = pagePoster,
                ),
            )
        }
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
            tabs[previousId]?.let { previous ->
                saveTabStateIfEnabled(previous)
                previous.webView.onPause()
            }
        }
        activeTabId = tabId
        val next = tabId?.let { id ->
            tabs[id]?.also { it.lastUsedOrder = ++lruCounter }?.webView
        }
        next?.onResume()
        return next
    }

    fun onHostPause() {
        activeTabId?.let { id -> tabs[id]?.let(::saveTabStateIfEnabled) }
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
        managed.navigationEpoch += 1L
        managed.lastBackFromUrl = ""
        managed.lastBackAtMs = 0L
        managed.currentPageUrl.set(normalized)
        managed.currentPagePosterUrl.set("")
        managed.webView.loadUrl(normalized)
        return normalized
    }

    fun reload(tabId: String) {
        tabs[tabId]?.webView?.reload()
    }

    fun stopLoading(tabId: String) {
        tabs[tabId]?.webView?.stopLoading()
    }

    /**
     * Returns [tabId] to the Start Page by bumping its navigation epoch and tearing down the live
     * WebView instead of loading `about:blank`, avoiding blank-history entries and stale callbacks.
     */
    fun goHome(tabId: String) {
        val managed = tabs.remove(tabId) ?: return
        managed.navigationEpoch += 1L
        managed.chromeHidden = false
        managed.lastBackFromUrl = ""
        managed.lastBackAtMs = 0L
        managed.currentPageUrl.set("")
        managed.currentPageTitle.set("")
        managed.currentPagePosterUrl.set("")
        if (activeTabId == tabId) {
            activeTabId = null
        }
        hibernatedTabIds.remove(tabId)
        stateStorage.deleteTabState(tabId)
        destroyWebView(managed.webView)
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
        hibernatedTabIds.clear()
        stateStorage.clearAll()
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
        hibernatedTabIds.remove(tabId)
        val removed = tabs.remove(tabId) ?: run {
            stateStorage.deleteTabState(tabId)
            return
        }
        if (activeTabId == tabId) {
            hideCustomView()
            activeTabId = null
        }
        stateStorage.deleteTabState(tabId)
        destroyWebView(removed.webView)
    }

    fun prunePersistedStates(activeTabIds: Set<String>) {
        hibernatedTabIds.retainAll(activeTabIds)
        if (!persistHistoryStates && hibernatedTabIds.isEmpty()) {
            stateStorage.clearAll()
        } else {
            val allowed = if (persistHistoryStates) activeTabIds else hibernatedTabIds.toSet()
            stateStorage.pruneTo(allowed)
        }
    }

    fun clearPersistedStates() {
        hibernatedTabIds.clear()
        stateStorage.clearAll()
    }

    private fun isMemoryTight(): Boolean = runCatching {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val minHeadroom = maxOf(info.threshold * 2L, (info.totalMem * LOW_MEMORY_HEADROOM_RATIO).toLong())
        info.lowMemory || info.availMem < minHeadroom
    }.getOrDefault(false)

    private fun hibernateOldestBackgroundTab() {
        val candidate = tabs.values
            .filter { it.id != activeTabId }
            .minByOrNull { it.lastUsedOrder }
            ?: return
        hibernateTab(candidate)
    }

    private fun hibernateBackgroundTabs(keepMaxBackground: Int) {
        val background = tabs.values
            .filter { it.id != activeTabId }
            .sortedBy { it.lastUsedOrder }
        val toEvict = (background.size - keepMaxBackground).coerceAtLeast(0)
        background.take(toEvict).forEach(::hibernateTab)
    }

    private fun hibernateTab(managed: ManagedBrowserTab) {
        tabs.remove(managed.id) ?: return
        if (!isShowingStartPage(managed)) {
            stateStorage.saveWebViewState(managed.id, managed.webView)
            hibernatedTabIds.add(managed.id)
        }
        destroyWebView(managed.webView)
    }

    private fun saveTabStateIfEnabled(managed: ManagedBrowserTab) {
        if (!persistHistoryStates || isShowingStartPage(managed)) return
        stateStorage.saveWebViewState(managed.id, managed.webView)
    }

    fun disposeAll() {
        hideCustomView()
        val all = tabs.values.toList()
        val popups = pendingPopupViews.toList()
        tabs.clear()
        pendingPopupViews.clear()
        activeTabId = null
        popups.forEach(::destroyWebView)
        all.forEach { destroyWebView(it.webView) }
        if (!disposed) {
            disposed = true
            runCatching { appContext.unregisterComponentCallbacks(memoryCallbacks) }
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
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = false
        }
        applyWebViewSecuritySettings(settings)
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
                WebSettingsCompat.setBackForwardCacheEnabled(settings, true)
            }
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
                if (!isHttpUrl(url)) return true
                if (request?.isForMainFrame == true &&
                    request.hasGesture() &&
                    tryInterceptDirectMediaLink(managed, url)
                ) {
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val safeUrl = url.orEmpty()
                if (isBlankUrl(safeUrl) || isStaleCallback(managed)) return
                val capturedEpoch = managed.navigationEpoch
                managed.currentPageUrl.set(safeUrl)
                managed.currentPagePosterUrl.set("")
                if (capturedEpoch == managed.navigationEpoch) {
                    callbacks?.onPageStarted(managed.id, safeUrl)
                }
                if (!managed.documentStartInstalled && view != null) {
                    BrowserSnifferBridge.injectFallbackScript(view)
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (isHttpUrl(safeUrl) && !isStaleCallback(managed)) {
                    managed.currentPageUrl.set(safeUrl)
                    val title = view?.title.orEmpty().ifBlank { managed.currentPageTitle.get() }
                    callbacks?.onPageCommitted(managed.id, safeUrl, title)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                val safeUrl = url.orEmpty()
                if (isBlankUrl(safeUrl) || isStaleCallback(managed)) return
                managed.currentPageUrl.set(safeUrl)
                callbacks?.onHistoryUpdated(
                    tabId = managed.id,
                    url = safeUrl,
                    canGoBack = view?.canGoBack() == true,
                    canGoForward = view?.canGoForward() == true,
                )
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (isBlankUrl(safeUrl) || isStaleCallback(managed)) return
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
                saveTabStateIfEnabled(managed)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                val failedUrl = request.url?.toString().orEmpty()
                if (failedUrl.isBlank() || isBlankUrl(failedUrl) || isStaleCallback(managed)) return
                callbacks?.onPageError(
                    tabId = managed.id,
                    url = failedUrl,
                    description = error?.description?.toString().orEmpty(),
                )
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                if (request?.isForMainFrame != true) return
                val statusCode = errorResponse?.statusCode ?: return
                if (statusCode < HTTP_ERROR_MIN_STATUS) return
                val failedUrl = request.url?.toString().orEmpty()
                if (failedUrl.isBlank() || isBlankUrl(failedUrl) || isStaleCallback(managed)) return
                val reason = errorResponse.reasonPhrase.orEmpty().trim()
                val description = if (reason.isNotEmpty()) "HTTP $statusCode $reason" else "HTTP $statusCode"
                callbacks?.onPageError(
                    tabId = managed.id,
                    url = failedUrl,
                    description = description,
                )
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?,
            ) {
                handler?.cancel()
                if (isStaleCallback(managed)) return
                val failedUrl = error?.url.orEmpty().ifBlank { managed.currentPageUrl.get() }
                if (failedUrl.isBlank() || isBlankUrl(failedUrl)) return
                callbacks?.onSslError(tabId = managed.id, url = failedUrl)
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                val crashedUrl = managed.currentPageUrl.get()
                if (tabs[managed.id] === managed) {
                    tabs.remove(managed.id)
                    if (activeTabId == managed.id) {
                        hideCustomView()
                        activeTabId = null
                    }
                }
                stateStorage.deleteTabState(managed.id)
                destroyWebView(managed.webView)
                callbacks?.onRenderProcessGone(
                    tabId = managed.id,
                    url = crashedUrl,
                    didCrash = detail?.didCrash() == true,
                )
                return true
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
        val pagePoster = managed.currentPagePosterUrl.get().takeIf { it.isNotBlank() }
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
                posterUrl = pagePoster,
            ),
        )
    }

    private fun isShowingStartPage(managed: ManagedBrowserTab): Boolean =
        managed.currentPageUrl.get().isEmpty()

    private fun isStaleCallback(managed: ManagedBrowserTab): Boolean =
        tabs[managed.id] !== managed || isShowingStartPage(managed)

    private fun createWebChromeClient(managed: ManagedBrowserTab): WebChromeClient =
        object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (isStaleCallback(managed)) return
                callbacks?.onProgressChanged(managed.id, newProgress.coerceIn(0, 100))
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (isStaleCallback(managed)) return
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

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean = handleCreateWindow(managed, view, isUserGesture, resultMsg)

            override fun onPermissionRequest(request: PermissionRequest?) {
                // Media-sniffing browser never grants camera, microphone, or DRM device access.
                request?.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                callback?.invoke(origin, false, false)
            }

            override fun onHideCustomView() {
                customViewCallback = null
                callbacks?.onHideCustomView()
            }
        }

    private fun handleDirectDownload(
        managed: ManagedBrowserTab,
        url: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) {
        val cleanUrl = url?.trim().orEmpty()
        if (!isHttpUrl(cleanUrl) || isStaleCallback(managed)) return
        val topPageUrl = managed.currentPageUrl.get()
        val effectiveUa = userAgent?.takeIf { it.isNotBlank() } ?: managed.currentUserAgent.get()
        val fileName = runCatching {
            URLUtil.guessFileName(cleanUrl, contentDisposition, mimeType)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val headers = BrowserSnifferBridge.captureAntiHotlinkHeaders(
            url = cleanUrl,
            pageUrl = topPageUrl,
            userAgent = effectiveUa,
            sourceOrigin = "",
            isMainFrame = true,
        )
        callbacks?.onDirectDownload(
            tabId = managed.id,
            resource = RawNetworkResource(
                url = cleanUrl,
                pageUrl = topPageUrl,
                pageTitle = managed.currentPageTitle.get().takeIf { it.isNotBlank() } ?: fileName,
                mimeType = mimeType?.takeIf { it.isNotBlank() },
                contentLengthBytes = contentLength.takeIf { it > 0L } ?: 0L,
                source = SniffedSource.INTERCEPT_REQUEST,
                headers = headers,
                detectedAtMs = System.currentTimeMillis(),
                suggestedFileName = fileName,
                posterUrl = managed.currentPagePosterUrl.get().takeIf { it.isNotBlank() },
            ),
        )
    }

    private fun applyWebViewSecuritySettings(settings: WebSettings) {
        settings.mixedContentMode = if (blockMixedContent) {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        } else {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, autoDarkening)
            }
        }
    }

    private fun tryInterceptDirectMediaLink(
        managed: ManagedBrowserTab,
        url: String,
    ): Boolean {
        if (!interceptDirectMedia || isStaleCallback(managed)) return false
        val topPageUrl = managed.currentPageUrl.get()
        val candidate = RawNetworkResource(
            url = url,
            pageUrl = topPageUrl,
            pageTitle = managed.currentPageTitle.get().takeIf { it.isNotBlank() },
            source = SniffedSource.INTERCEPT_REQUEST,
            headers = BrowserSnifferBridge.captureAntiHotlinkHeaders(
                url = url,
                pageUrl = topPageUrl,
                userAgent = managed.currentUserAgent.get(),
                sourceOrigin = "",
                isMainFrame = true,
            ),
            detectedAtMs = System.currentTimeMillis(),
            posterUrl = managed.currentPagePosterUrl.get().takeIf { it.isNotBlank() },
        )
        val kind = MediaSnifferAccumulator.classify(candidate)
        if (kind != SniffedMediaKind.DIRECT_VIDEO && kind != SniffedMediaKind.HLS_PLAYLIST) {
            return false
        }
        callbacks?.onDirectDownload(tabId = managed.id, resource = candidate)
        return true
    }

    private fun handleCreateWindow(
        sourceManaged: ManagedBrowserTab,
        sourceView: WebView?,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean {
        if (!isUserGesture || resultMsg == null) return false
        val hitUrl = sourceView?.hitTestResult?.extra?.trim().orEmpty()
        if (isHttpUrl(hitUrl)) {
            if (!tryInterceptDirectMediaLink(sourceManaged, hitUrl)) {
                callbacks?.onOpenNewTabRequested(hitUrl)
            }
            return false
        }
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        val tempWebView = WebView(contextWrapper)
        pendingPopupViews.add(tempWebView)
        val cleanup = Runnable { destroyPendingPopup(tempWebView) }
        tempWebView.webViewClient = object : WebViewClient() {
            private var handled = false

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val targetUrl = request?.url?.toString().orEmpty()
                if (!handled && isHttpUrl(targetUrl)) {
                    handled = true
                    if (!tryInterceptDirectMediaLink(sourceManaged, targetUrl)) {
                        callbacks?.onOpenNewTabRequested(targetUrl)
                    }
                }
                tempWebView.removeCallbacks(cleanup)
                tempWebView.post(cleanup)
                return true
            }
        }
        tempWebView.postDelayed(cleanup, POPUP_CLEANUP_DELAY_MS)
        transport.webView = tempWebView
        resultMsg.sendToTarget()
        return true
    }

    private fun destroyPendingPopup(webView: WebView) {
        if (pendingPopupViews.remove(webView)) {
            destroyWebView(webView)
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
        /** Sanity ceiling against runaway popup loops; actual live WebViews scale by free RAM. */
        const val MAX_TABS = 100
        private const val LOW_MEMORY_HEADROOM_RATIO = 0.10
        private const val HTTP_ERROR_MIN_STATUS = 400
        private const val POPUP_CLEANUP_DELAY_MS = 5_000L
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
