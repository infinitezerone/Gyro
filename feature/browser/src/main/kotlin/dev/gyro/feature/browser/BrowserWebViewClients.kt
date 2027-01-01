package dev.gyro.feature.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.ui.component.browser.BrowserFaviconCache
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val HTTP_ERROR_MIN_STATUS = 400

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
    var parkedOnStartPage = false
    var lastUsedOrder = 0L
    var lastBackFromUrl = ""
    var lastBackAtMs = 0L
    var isDesktopMode: Boolean
        get() = userAgentPreset != BrowserUserAgentPreset.DEFAULT
        set(value) {
            userAgentPreset = if (value) BrowserUserAgentPreset.DESKTOP_CHROME else BrowserUserAgentPreset.DEFAULT
        }
}

internal fun applyBrowserWebViewSecuritySettings(
    settings: WebSettings,
    blockMixedContent: Boolean,
    autoDarkening: Boolean,
) {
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

@SuppressLint("ClickableViewAccessibility")
internal fun attachBrowserScrollListener(
    managed: ManagedBrowserTab,
    onChromeHiddenChanged: (tabId: String, hidden: Boolean) -> Unit,
) {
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
                    val triggerDistance = touchSlop * 2f
                    if (!managed.chromeHidden && accumDy > triggerDistance) {
                        managed.chromeHidden = true
                        accumDy = 0f
                        onChromeHiddenChanged(managed.id, true)
                    } else if (managed.chromeHidden && accumDy < -triggerDistance) {
                        managed.chromeHidden = false
                        accumDy = 0f
                        onChromeHiddenChanged(managed.id, false)
                    }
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
            onChromeHiddenChanged(managed.id, false)
        }
    }
}

internal fun createBrowserWebViewClient(
    managed: ManagedBrowserTab,
    requestInterceptor: BrowserRequestInterceptor,
    callbacksProvider: () -> BrowserTabCallbacks?,
    isStaleCallback: (ManagedBrowserTab) -> Boolean,
    saveTabStateIfEnabled: (ManagedBrowserTab) -> Unit,
    onRenderProcessGone: (ManagedBrowserTab, RenderProcessGoneDetail?) -> Unit,
): WebViewClient = object : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        val url = request?.url?.toString().orEmpty()
        if (!isHttpUrl(url)) return true
        if (request?.isForMainFrame == true &&
            request.hasGesture() &&
            requestInterceptor.tryInterceptDirectMediaLink(managed, url)
        ) {
            return true
        }
        return false
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        val safeUrl = url.orEmpty()
        if (isBlankUrl(safeUrl) || isStaleCallback(managed)) return
        val capturedEpoch = managed.navigationEpoch
        val prevKey = normalizePageKey(managed.currentPageUrl.get())
        val nextKey = normalizePageKey(safeUrl)
        managed.currentPageUrl.set(safeUrl)
        managed.currentPagePosterUrl.set("")
        if (prevKey.isNotEmpty() && prevKey != nextKey) {
            managed.currentPageTitle.set("")
        }
        if (capturedEpoch == managed.navigationEpoch) {
            callbacksProvider()?.onPageStarted(managed.id, safeUrl)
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
            callbacksProvider()?.onPageCommitted(managed.id, safeUrl, title)
        }
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        val safeUrl = url.orEmpty()
        if (isBlankUrl(safeUrl) || isStaleCallback(managed)) return
        managed.currentPageUrl.set(safeUrl)
        callbacksProvider()?.onHistoryUpdated(
            tabId = managed.id,
            url = safeUrl,
            canGoBack = view?.canGoBack() == true,
            canGoForward = view?.canGoForward() == true,
        )
        BrowserSnifferRescan.trigger(view)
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
        callbacksProvider()?.onPageFinished(
            tabId = managed.id,
            url = safeUrl,
            title = safeTitle,
            canGoBack = view?.canGoBack() == true,
            canGoForward = view?.canGoForward() == true,
        )
        if (isHttpUrl(safeUrl)) {
            callbacksProvider()?.onPageCommitted(managed.id, safeUrl, safeTitle)
        }
        BrowserSnifferRescan.trigger(view)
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
        callbacksProvider()?.onPageError(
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
        callbacksProvider()?.onPageError(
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
        callbacksProvider()?.onSslError(tabId = managed.id, url = failedUrl)
    }

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
    ): Boolean {
        onRenderProcessGone(managed, detail)
        return true
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? = requestInterceptor.shouldInterceptRequest(managed, request)
}

internal fun createBrowserWebChromeClient(
    appContext: Context,
    managed: ManagedBrowserTab,
    callbacksProvider: () -> BrowserTabCallbacks?,
    isStaleCallback: (ManagedBrowserTab) -> Boolean,
    onShowCustomView: (View, WebChromeClient.CustomViewCallback) -> Unit,
    onHideCustomView: () -> Unit,
    onCreateWindow: (ManagedBrowserTab, WebView?, Boolean, Message?) -> Boolean,
): WebChromeClient = object : WebChromeClient() {
    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        if (isStaleCallback(managed)) return
        callbacksProvider()?.onProgressChanged(managed.id, newProgress.coerceIn(0, 100))
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        if (isStaleCallback(managed)) return
        val safeTitle = title.orEmpty().trim()
        if (safeTitle.isNotEmpty() && !isBlankUrl(safeTitle)) {
            managed.currentPageTitle.set(safeTitle)
            callbacksProvider()?.onTitleChanged(managed.id, safeTitle)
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
        onShowCustomView(view, callback)
    }

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean = onCreateWindow(managed, view, isUserGesture, resultMsg)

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
        onHideCustomView()
    }
}
