package dev.gyro.feature.browser

import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewFeature
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.model.SniffedSource
import java.io.ByteArrayInputStream
import java.lang.ref.WeakReference
import java.net.URI
import java.util.Locale

/**
 * Handles ad-host filtering, media sniffing (WebMessage, WebView request interception, and
 * ServiceWorker interception), and direct media/download link handoff for live browser tabs.
 */
internal class BrowserRequestInterceptor(
    initialAdBlockEnabled: Boolean,
    private val callbacksProvider: () -> BrowserTabCallbacks?,
    private val isStaleCallback: (ManagedBrowserTab) -> Boolean,
    private val tabForOrigin: (origin: String) -> ManagedBrowserTab?,
) {
    @Volatile
    var adBlockEnabled: Boolean = initialAdBlockEnabled

    @Volatile
    var interceptDirectMedia: Boolean = true

    fun installSnifferListener(managed: ManagedBrowserTab) {
        val tabId = managed.id
        BrowserSnifferBridge.installWebMessageListener(managed.webView) { payload, sourceOrigin, isMainFrame ->
            if (payload.isRouteChanged) {
                if (isMainFrame && isHttpUrl(payload.url)) {
                    if (isStaleCallback(managed)) return@installWebMessageListener
                    managed.currentPageUrl.set(payload.url)
                    managed.currentPagePosterUrl.set("")
                    callbacksProvider()?.onSpaRouteChanged(tabId, payload.url)
                }
                return@installWebMessageListener
            }
            if (payload.isPagePoster) {
                if (isMainFrame && !isStaleCallback(managed)) {
                    val cleanPoster = payload.posterUrl?.trim().orEmpty()
                    if (isHttpUrl(cleanPoster)) {
                        managed.currentPagePosterUrl.set(cleanPoster)
                        callbacksProvider()?.onPagePosterDetected(tabId, managed.currentPageUrl.get(), cleanPoster)
                    }
                }
                return@installWebMessageListener
            }
            if (payload.isBlobHint) {
                callbacksProvider()?.onBlobVideoDetected(tabId)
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
            callbacksProvider()?.onMediaCandidate(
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

    fun shouldInterceptRequest(
        managed: ManagedBrowserTab,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        if (shouldBlockRequest(request)) {
            return emptyBlockedResponse()
        }
        interceptMediaRequest(managed, request)
        return null
    }

    fun interceptServiceWorkerRequest(request: WebResourceRequest?): WebResourceResponse? {
        if (shouldBlockRequest(request)) {
            return emptyBlockedResponse()
        }
        val referer = request?.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            .orEmpty()
        val refererOrigin = extractUrlOrigin(referer)
        if (refererOrigin.isEmpty()) return null
        // Only route ServiceWorker requests to a tab whose page origin matches Referer,
        // avoiding foreign-tab attribution or leaking another tab's Referer/pageUrl.
        val target = tabForOrigin(refererOrigin) ?: return null
        interceptMediaRequest(target, request)
        return null
    }

    fun handleDirectDownload(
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
        callbacksProvider()?.onDirectDownload(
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

    fun tryInterceptDirectMediaLink(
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
        callbacksProvider()?.onDirectDownload(tabId = managed.id, resource = candidate)
        return true
    }

    private fun shouldBlockRequest(request: WebResourceRequest?): Boolean {
        if (!adBlockEnabled || request?.isForMainFrame != false) return false
        val reqUrl = request.url?.toString().orEmpty()
        if (!isHttpUrl(reqUrl)) return false
        return MediaSnifferAccumulator.isKnownAdHost(reqUrl)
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
        callbacksProvider()?.onMediaCandidate(
            tabId = managed.id,
            resource = probe.copy(
                pageTitle = pageTitle,
                headers = mergedHeaders,
                detectedAtMs = System.currentTimeMillis(),
                posterUrl = pagePoster,
            ),
        )
    }

    private fun emptyBlockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    companion object {
        private val swLock = Any()
        private var swRefCount = 0
        private var activeSwInterceptor: WeakReference<BrowserRequestInterceptor>? = null

        fun acquireServiceWorkerHook(interceptor: BrowserRequestInterceptor) {
            synchronized(swLock) {
                activeSwInterceptor = WeakReference(interceptor)
                swRefCount += 1
                if (swRefCount == 1) {
                    runCatching {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
                            ServiceWorkerController.getInstance().setServiceWorkerClient(
                                object : ServiceWorkerClient() {
                                    override fun shouldInterceptRequest(
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val current = synchronized(swLock) { activeSwInterceptor?.get() }
                                        return current?.interceptServiceWorkerRequest(request)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        fun setActiveServiceWorkerHook(interceptor: BrowserRequestInterceptor) {
            synchronized(swLock) {
                activeSwInterceptor = WeakReference(interceptor)
            }
        }

        fun releaseServiceWorkerHook(interceptor: BrowserRequestInterceptor) {
            synchronized(swLock) {
                if (activeSwInterceptor?.get() === interceptor) {
                    activeSwInterceptor = null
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

internal fun extractUrlOrigin(rawUrl: String): String {
    val clean = rawUrl.trim()
    if (!isHttpUrl(clean)) return ""
    return runCatching {
        val uri = URI(clean)
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (scheme.isEmpty() || host.isEmpty()) return@runCatching ""
        val port = uri.port
        val isDefault = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        val portPart = if (port > 0 && !isDefault) ":$port" else ""
        "$scheme://$host$portPart"
    }.getOrDefault("")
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
