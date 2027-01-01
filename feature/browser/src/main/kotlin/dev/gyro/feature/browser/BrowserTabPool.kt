package dev.gyro.feature.browser

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebBackForwardList
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

private const val BACK_REDIRECT_GUARD_MS = 2_000L

/**
 * Holds live [WebView] instances outside [BrowserViewModel] to prevent Context/View leaks.
 * Keeps background tabs paused without reloading, hibernates LRU tabs under memory pressure,
 * and cleanly destroys removed/disposed tabs.
 */
internal class BrowserTabPool(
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

    private val requestInterceptor = BrowserRequestInterceptor(
        initialAdBlockEnabled = initialAdBlockEnabled,
        callbacksProvider = { callbacks },
        isStaleCallback = ::isStaleCallback,
        tabForOrigin = { origin ->
            tabs.values.firstOrNull { managed ->
                extractUrlOrigin(managed.currentPageUrl.get()) == origin
            }
        },
    )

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
    private var blockThirdPartyCookies: Boolean = initialBlockThirdPartyCookies

    @Volatile
    private var persistHistoryStates: Boolean = false

    @Volatile
    private var blockMixedContent: Boolean = false

    @Volatile
    private var autoDarkening: Boolean = false

    init {
        BrowserRequestInterceptor.acquireServiceWorkerHook(requestInterceptor)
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
        interceptDirectMedia: Boolean = requestInterceptor.interceptDirectMedia,
    ) {
        requestInterceptor.adBlockEnabled = adBlockEnabled
        requestInterceptor.interceptDirectMedia = interceptDirectMedia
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
            tabs.values.forEach { managed ->
                applyBrowserWebViewSecuritySettings(
                    settings = managed.webView.settings,
                    blockMixedContent = this.blockMixedContent,
                    autoDarkening = this.autoDarkening,
                )
            }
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
            requestInterceptor.handleDirectDownload(
                managed = managed,
                url = url,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                mimeType = mimeType,
                contentLength = contentLength,
            )
        }
        attachBrowserScrollListener(managed) { id, hidden ->
            callbacks?.onChromeHiddenChanged(id, hidden)
        }
        requestInterceptor.installSnifferListener(managed)
        webView.webViewClient = createBrowserWebViewClient(
            managed = managed,
            requestInterceptor = requestInterceptor,
            callbacksProvider = { callbacks },
            isStaleCallback = ::isStaleCallback,
            saveTabStateIfEnabled = ::saveTabStateIfEnabled,
            onRenderProcessGone = ::handleRenderProcessGone,
        )
        webView.webChromeClient = createBrowserWebChromeClient(
            appContext = appContext,
            managed = managed,
            callbacksProvider = { callbacks },
            isStaleCallback = ::isStaleCallback,
            onShowCustomView = ::showCustomView,
            onHideCustomView = {
                customViewCallback = null
                callbacks?.onHideCustomView()
            },
            onCreateWindow = ::handleCreateWindow,
        )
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

    fun activateTab(tabId: String?): WebView? {
        BrowserRequestInterceptor.setActiveServiceWorkerHook(requestInterceptor)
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
     * Parks [tabId]'s live [WebView] offscreen instead of destroying it so Forward from the Start
     * Page restores the full back/forward stack, scroll position, and DOM without reloading.
     */
    fun goHome(tabId: String) {
        val managed = tabs[tabId] ?: return
        managed.parkedOnStartPage = true
        managed.chromeHidden = false
        managed.lastBackFromUrl = ""
        managed.lastBackAtMs = 0L
        runCatching { managed.webView.evaluateJavascript(PAUSE_MEDIA_SCRIPT, null) }
        managed.webView.onPause()
        if (activeTabId == tabId) {
            activeTabId = null
        }
        saveTabStateIfEnabled(managed)
    }

    /** Restores a parked Start Page [WebView] with its existing history stack intact. */
    fun unparkTab(tabId: String): Pair<WebView, ParkedTabRestoreInfo>? {
        val managed = tabs[tabId] ?: return null
        if (!managed.parkedOnStartPage) return null
        managed.parkedOnStartPage = false
        managed.lastUsedOrder = ++lruCounter
        activeTabId = tabId
        managed.webView.onResume()
        val url = managed.webView.url?.takeUnless(::isBlankUrl) ?: managed.currentPageUrl.get()
        if (url.isBlank()) return null
        val title = managed.webView.title?.takeUnless(::isBlankUrl) ?: managed.currentPageTitle.get()
        managed.currentPageUrl.set(url)
        managed.currentPageTitle.set(title)
        BrowserSnifferRescan.trigger(managed.webView)
        return managed.webView to ParkedTabRestoreInfo(
            url = url,
            title = title,
            canGoBack = managed.webView.canGoBack(),
            canGoForward = managed.webView.canGoForward(),
        )
    }

    /** Tears down a live or parked [WebView] (e.g. when starting fresh from the Start Page). */
    fun discardTab(tabId: String) {
        val managed = tabs.remove(tabId) ?: return
        managed.navigationEpoch += 1L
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
        list: WebBackForwardList,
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

    fun setDesktopMode(tabId: String, enabled: Boolean): Boolean = setUserAgent(
        tabId = tabId,
        preset = if (enabled) BrowserUserAgentPreset.DESKTOP_CHROME else BrowserUserAgentPreset.DEFAULT,
        customUserAgent = "",
    )

    fun setUserAgent(
        tabId: String,
        preset: BrowserUserAgentPreset,
        customUserAgent: String = "",
    ): Boolean {
        val managed = tabs[tabId] ?: return false
        val cleanCustom = customUserAgent.trim()
        if (managed.userAgentPreset == preset && managed.customUserAgent == cleanCustom) return false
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
            return true
        }
        return false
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

    private fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        customViewCallback?.let { previous ->
            runCatching { previous.onCustomViewHidden() }
        }
        customViewCallback = callback
        callbacks?.onShowCustomView(view, callback)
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

    private fun isShowingStartPage(managed: ManagedBrowserTab): Boolean =
        managed.currentPageUrl.get().isEmpty()

    private fun isStaleCallback(managed: ManagedBrowserTab): Boolean =
        tabs[managed.id] !== managed || managed.parkedOnStartPage || isShowingStartPage(managed)

    private fun handleRenderProcessGone(
        managed: ManagedBrowserTab,
        detail: RenderProcessGoneDetail?,
    ) {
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
            BrowserRequestInterceptor.releaseServiceWorkerHook(requestInterceptor)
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
        applyBrowserWebViewSecuritySettings(
            settings = settings,
            blockMixedContent = blockMixedContent,
            autoDarkening = autoDarkening,
        )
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

    private fun handleCreateWindow(
        sourceManaged: ManagedBrowserTab,
        sourceView: WebView?,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean {
        if (!isUserGesture || resultMsg == null) return false
        val hitUrl = sourceView?.hitTestResult?.extra?.trim().orEmpty()
        if (isHttpUrl(hitUrl)) {
            if (!requestInterceptor.tryInterceptDirectMediaLink(sourceManaged, hitUrl)) {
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
                    if (!requestInterceptor.tryInterceptDirectMediaLink(sourceManaged, targetUrl)) {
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
        private const val POPUP_CLEANUP_DELAY_MS = 5_000L
        private const val PAUSE_MEDIA_SCRIPT =
            "(function(){try{var m=document.querySelectorAll('video,audio');" +
                "for(var i=0;i<m.length;i++){m[i].pause();}}catch(e){}})();"
    }
}

internal data class ParkedTabRestoreInfo(
    val url: String,
    val title: String,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
)
