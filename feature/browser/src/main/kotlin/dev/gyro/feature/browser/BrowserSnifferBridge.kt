package dev.gyro.feature.browser

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.gyro.core.model.SniffedSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal data class SnifferJsPayload(
    val url: String,
    val mimeType: String? = null,
    val contentLengthBytes: Long = -1L,
    val durationMs: Long = -1L,
    val resolutionLabel: String? = null,
    val source: SniffedSource = SniffedSource.DOM_VIDEO,
)

/**
 * WebView JS injection, message parsing, desktop UA switching, and anti-hotlink header capture.
 */
internal object BrowserSnifferBridge {

    const val MESSAGE_OBJECT_NAME = "GyroSnifferBridge"

    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private const val DESKTOP_FULL_VERSION = "131.0.6778.108"
    private const val DESKTOP_PLATFORM = "Windows"
    private const val DESKTOP_PLATFORM_VERSION = "15.0.0"
    private const val DESKTOP_ARCHITECTURE = "x86"
    private const val DESKTOP_BITNESS = 64
    private const val MILLIS_PER_SECOND = 1000.0
    private const val MAX_JSON_LENGTH = 8192

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val ALL_ORIGINS = setOf("*")

    /**
     * Self-contained ES5/ES6 script injected before page scripts when supported, with safe fallback
     * re-injection on page start/finish. Guarded against double installation.
     */
    const val SNIFFER_SCRIPT: String = """
(function() {
  if (window.__gyroSnifferInstalled) return;
  window.__gyroSnifferInstalled = true;

  function toAbsUrl(raw) {
    if (!raw || typeof raw !== 'string') return '';
    try {
      return new URL(raw, window.location.href).href;
    } catch (e) {
      return raw;
    }
  }

  function postCandidate(payload) {
    try {
      if (!payload || !payload.url) return;
      var abs = toAbsUrl(payload.url);
      if (!abs || (abs.indexOf('http://') !== 0 && abs.indexOf('https://') !== 0)) return;
      payload.url = abs;
      if (window.GyroSnifferBridge && typeof window.GyroSnifferBridge.postMessage === 'function') {
        window.GyroSnifferBridge.postMessage(JSON.stringify(payload));
      }
    } catch (e) {}
  }

  function parseLen(val) {
    if (!val) return -1;
    var n = parseInt(val, 10);
    return isNaN(n) || n < 0 ? -1 : n;
  }

  function hookFetch() {
    if (typeof window.fetch !== 'function') return;
    var origFetch = window.fetch;
    window.fetch = function(input, init) {
      var reqUrl = '';
      try {
        reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
      } catch (e) {}
      return origFetch.apply(this, arguments).then(function(resp) {
        try {
          var finalUrl = (resp && resp.url) ? resp.url : reqUrl;
          var mime = '';
          var len = -1;
          if (resp && resp.headers && typeof resp.headers.get === 'function') {
            mime = resp.headers.get('content-type') || '';
            len = parseLen(resp.headers.get('content-length'));
          }
          if (finalUrl) {
            postCandidate({
              source: 'JS_FETCH',
              url: finalUrl,
              mimeType: mime || null,
              contentLengthBytes: len
            });
          }
        } catch (e) {}
        return resp;
      });
    };
  }

  function hookXhr() {
    var proto = window.XMLHttpRequest && window.XMLHttpRequest.prototype;
    if (!proto) return;
    var origOpen = proto.open;
    var origSend = proto.send;
    proto.open = function(method, url) {
      try { this.__gyroUrl = typeof url === 'string' ? url : String(url || ''); } catch (e) {}
      return origOpen.apply(this, arguments);
    };
    proto.send = function() {
      var xhr = this;
      try {
        xhr.addEventListener('loadend', function() {
          try {
            var finalUrl = xhr.responseURL || xhr.__gyroUrl || '';
            var mime = '';
            var len = -1;
            try { mime = xhr.getResponseHeader('content-type') || ''; } catch (e) {}
            try { len = parseLen(xhr.getResponseHeader('content-length')); } catch (e) {}
            if (finalUrl) {
              postCandidate({
                source: 'JS_XHR',
                url: finalUrl,
                mimeType: mime || null,
                contentLengthBytes: len
              });
            }
          } catch (e) {}
        }, { once: true });
      } catch (e) {}
      return origSend.apply(this, arguments);
    };
  }

  function inspectVideo(el) {
    if (!el) return;
    try {
      var src = el.currentSrc || el.getAttribute('src') || '';
      var dur = (typeof el.duration === 'number' && isFinite(el.duration) && el.duration > 0)
        ? Math.round(el.duration * 1000) : -1;
      var w = el.videoWidth || 0;
      var h = el.videoHeight || 0;
      if (src) {
        postCandidate({
          source: 'DOM_VIDEO',
          url: src,
          durationMs: dur,
          width: w,
          height: h
        });
      }
      var sources = el.querySelectorAll ? el.querySelectorAll('source[src]') : [];
      for (var i = 0; i < sources.length; i++) {
        var s = sources[i];
        postCandidate({
          source: 'DOM_VIDEO',
          url: s.getAttribute('src') || '',
          mimeType: s.getAttribute('type') || null,
          durationMs: dur,
          width: w,
          height: h
        });
      }
    } catch (e) {}
  }

  function scanDom(root) {
    if (!root || !root.querySelectorAll) return;
    try {
      var videos = root.querySelectorAll('video');
      for (var i = 0; i < videos.length; i++) inspectVideo(videos[i]);
      var sources = root.querySelectorAll('source[src]');
      for (var j = 0; j < sources.length; j++) {
        var src = sources[j].getAttribute('src') || '';
        if (src) {
          postCandidate({
            source: 'DOM_VIDEO',
            url: src,
            mimeType: sources[j].getAttribute('type') || null
          });
        }
      }
    } catch (e) {}
  }

  function observeDom() {
    var target = document.documentElement || document;
    if (!target || typeof MutationObserver !== 'function') return;
    scanDom(document);
    var observer = new MutationObserver(function(mutations) {
      for (var i = 0; i < mutations.length; i++) {
        var m = mutations[i];
        if (m.type === 'attributes' && m.target) {
          var tag = (m.target.tagName || '').toLowerCase();
          if (tag === 'video') inspectVideo(m.target);
          else if (tag === 'source') {
            var s = m.target.getAttribute('src') || '';
            if (s) postCandidate({ source: 'DOM_VIDEO', url: s, mimeType: m.target.getAttribute('type') || null });
          }
        } else if (m.addedNodes) {
          for (var j = 0; j < m.addedNodes.length; j++) {
            var node = m.addedNodes[j];
            if (!node || node.nodeType !== 1) continue;
            var nTag = (node.tagName || '').toLowerCase();
            if (nTag === 'video') inspectVideo(node);
            else if (nTag === 'source') {
              var srcAttr = node.getAttribute('src') || '';
              if (srcAttr) postCandidate({ source: 'DOM_VIDEO', url: srcAttr, mimeType: node.getAttribute('type') || null });
            } else {
              scanDom(node);
            }
          }
        }
      }
    });
    observer.observe(target, { childList: true, subtree: true, attributes: true, attributeFilter: ['src'] });

    document.addEventListener('loadedmetadata', function(e) {
      if (e && e.target && (e.target.tagName || '').toLowerCase() === 'video') inspectVideo(e.target);
    }, true);
    document.addEventListener('play', function(e) {
      if (e && e.target && (e.target.tagName || '').toLowerCase() === 'video') inspectVideo(e.target);
    }, true);
  }

  hookFetch();
  hookXhr();
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', observeDom, { once: true });
  } else {
    observeDom();
  }
})();
"""

    fun installDocumentStartScript(webView: WebView): Boolean =
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(webView, SNIFFER_SCRIPT, ALL_ORIGINS)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }

    fun injectFallbackScript(webView: WebView) {
        try {
            webView.evaluateJavascript(SNIFFER_SCRIPT, null)
        } catch (_: Exception) {
            // Safe no-op if WebView is already tearing down.
        }
    }

    fun installWebMessageListener(
        webView: WebView,
        onCandidate: (payload: SnifferJsPayload, sourceOrigin: String, isMainFrame: Boolean) -> Unit,
    ): Boolean = try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                MESSAGE_OBJECT_NAME,
                ALL_ORIGINS,
            ) { _, message, sourceOrigin, isMainFrame, _ ->
                val raw = message.data ?: return@addWebMessageListener
                val origin = sourceOrigin.toString()
                parseJsPayload(raw)?.let { payload ->
                    onCandidate(payload, origin, isMainFrame)
                }
            }
            true
        } else {
            false
        }
    } catch (_: Exception) {
        false
    }

    fun removeWebMessageListener(webView: WebView) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.removeWebMessageListener(webView, MESSAGE_OBJECT_NAME)
            }
        } catch (_: Exception) {
            // Ignore teardown errors on older WebView builds.
        }
    }

    fun readUserAgentMetadata(webView: WebView): UserAgentMetadata? = try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            WebSettingsCompat.getUserAgentMetadata(webView.settings)
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }

    fun applyDesktopMode(
        webView: WebView,
        enabled: Boolean,
        defaultUserAgent: String,
        defaultMetadata: UserAgentMetadata?,
    ) {
        val settings = webView.settings
        settings.userAgentString = if (enabled) DESKTOP_USER_AGENT else defaultUserAgent
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val targetMetadata = if (enabled) {
                    buildDesktopMetadata()
                } else {
                    defaultMetadata
                }
                if (targetMetadata != null) {
                    WebSettingsCompat.setUserAgentMetadata(settings, targetMetadata)
                }
            }
        } catch (_: Exception) {
            // UA string override remains active even if client hints override fails.
        }
    }

    private fun buildDesktopMetadata(): UserAgentMetadata =
        UserAgentMetadata.Builder()
            .setMobile(false)
            .setPlatform(DESKTOP_PLATFORM)
            .setPlatformVersion(DESKTOP_PLATFORM_VERSION)
            .setArchitecture(DESKTOP_ARCHITECTURE)
            .setBitness(DESKTOP_BITNESS)
            .setModel("")
            .setFullVersion(DESKTOP_FULL_VERSION)
            .build()

    private val MULTI_PART_PUBLIC_SUFFIXES = setOf(
        "co.uk", "ac.uk", "org.uk",
        "com.cn", "net.cn", "org.cn", "gov.cn",
        "com.au", "org.au", "net.au",
        "co.jp", "ne.jp", "or.jp",
        "co.nz", "co.kr", "com.sg", "com.in",
        "co.za", "co.id", "com.mx", "com.tr", "com.ar",
        "com.my", "com.ph", "com.vn", "co.th",
        "com.br", "com.hk", "com.tw",
    )

    private val SHARED_TENANT_HOSTS = setOf(
        "cloudfront.net",
        "github.io",
        "pages.dev",
        "vercel.app",
        "workers.dev",
        "aliyuncs.com",
        "myqcloud.com",
        "amazonaws.com",
    )

    internal fun shouldAttachCookiesForOrigin(
        targetUrl: String,
        sourceOrigin: String,
    ): Boolean {
        if (!isHttpUrl(sourceOrigin)) return false
        val targetHost = extractHost(targetUrl)
        val originHost = extractHost(sourceOrigin)
        if (targetHost.isEmpty() || originHost.isEmpty()) return false
        if (targetHost == originHost) return true
        val targetSite = registrableSite(targetHost)
        val originSite = registrableSite(originHost)
        if (targetSite.isEmpty() || targetSite != originSite) return false
        return targetSite !in SHARED_TENANT_HOSTS
    }

    private fun registrableSite(host: String): String {
        val clean = host.trim().lowercase().trimEnd('.')
        if (clean.isEmpty()) return ""
        val isIp = clean.all { it.isDigit() || it == '.' } || clean.startsWith('[')
        if (isIp || !clean.contains('.')) return clean
        val labels = clean.split('.')
        if (labels.size <= 2) return clean
        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (lastTwo in MULTI_PART_PUBLIC_SUFFIXES && labels.size >= 3) {
            "${labels[labels.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun captureAntiHotlinkHeaders(
        url: String,
        pageUrl: String,
        userAgent: String,
        sourceOrigin: String? = null,
        isMainFrame: Boolean = true,
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        val allowCookies = if (sourceOrigin != null) {
            shouldAttachCookiesForOrigin(url, sourceOrigin)
        } else {
            true
        }
        if (allowCookies) {
            val cookie = try {
                CookieManager.getInstance().getCookie(url)
            } catch (_: Exception) {
                null
            }
            if (!cookie.isNullOrBlank()) {
                headers["Cookie"] = cookie.trim()
            }
        }
        val cleanOrigin = sourceOrigin?.trim()?.trimEnd('/').orEmpty()
        val referer = when {
            !isMainFrame -> if (isHttpUrl(cleanOrigin)) cleanOrigin else ""
            isHttpUrl(pageUrl) -> pageUrl.trim()
            else -> ""
        }
        if (referer.isNotEmpty()) {
            headers["Referer"] = referer
        }
        if (userAgent.isNotBlank()) {
            headers["User-Agent"] = userAgent.trim()
        }
        return headers
    }

    internal fun parseJsPayload(rawJson: String): SnifferJsPayload? {
        if (rawJson.isBlank() || rawJson.length > MAX_JSON_LENGTH) return null
        val obj = try {
            lenientJson.parseToJsonElement(rawJson).jsonObject
        } catch (_: Exception) {
            return null
        }
        val url = obj.stringOrNull("url")?.trim() ?: return null
        if (!isHttpUrl(url)) return null

        val source = when (obj.stringOrNull("source")) {
            "JS_FETCH" -> SniffedSource.JS_FETCH
            "JS_XHR" -> SniffedSource.JS_XHR
            else -> SniffedSource.DOM_VIDEO
        }
        val mime = obj.stringOrNull("mimeType")?.trim()?.takeIf { it.isNotEmpty() }
        val length = obj.longOrDefault("contentLengthBytes", -1L).takeIf { it >= 0L } ?: -1L
        val duration = parseDurationMs(obj)
        val resolution = parseResolutionLabel(obj)
        return SnifferJsPayload(
            url = url,
            mimeType = mime,
            contentLengthBytes = length,
            durationMs = duration,
            resolutionLabel = resolution,
            source = source,
        )
    }

    private fun parseDurationMs(obj: JsonObject): Long {
        val ms = obj.longOrDefault("durationMs", -1L)
        if (ms > 0L) return ms
        val sec = try {
            obj["durationSec"]?.jsonPrimitive?.doubleOrNull
        } catch (_: Exception) {
            null
        }
        return if (sec != null && sec > 0.0) (sec * MILLIS_PER_SECOND).toLong() else -1L
    }

    private fun parseResolutionLabel(obj: JsonObject): String? {
        val height = obj.intOrDefault("height", 0)
        val width = obj.intOrDefault("width", 0)
        return when {
            height > 0 && width > 0 -> "${width}x${height}"
            height > 0 -> "${height}p"
            else -> null
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? = try {
        get(key)?.jsonPrimitive?.contentOrNull
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.longOrDefault(key: String, default: Long): Long = try {
        get(key)?.jsonPrimitive?.longOrNull ?: default
    } catch (_: Exception) {
        default
    }

    private fun JsonObject.intOrDefault(key: String, default: Int): Int = try {
        get(key)?.jsonPrimitive?.intOrNull ?: default
    } catch (_: Exception) {
        default
    }
}
