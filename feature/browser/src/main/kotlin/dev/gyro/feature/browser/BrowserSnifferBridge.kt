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
import java.net.URLDecoder
import java.util.Locale

enum class BrowserUserAgentPreset {
    DEFAULT,
    DESKTOP_CHROME,
    DESKTOP_SAFARI,
    IPAD,
    CUSTOM,
}

internal data class SnifferJsPayload(
    val url: String,
    val mimeType: String? = null,
    val contentLengthBytes: Long = -1L,
    val durationMs: Long = -1L,
    val resolutionLabel: String? = null,
    val source: SniffedSource = SniffedSource.DOM_VIDEO,
    val suggestedFileName: String? = null,
    val posterUrl: String? = null,
    val isBlobHint: Boolean = false,
    val isRouteChanged: Boolean = false,
    val isPagePoster: Boolean = false,
)

/**
 * WebView JS injection, message parsing, desktop UA switching, and anti-hotlink header capture.
 */
internal object BrowserSnifferBridge {

    const val MESSAGE_OBJECT_NAME = "GyroSnifferBridge"

    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    const val DESKTOP_SAFARI_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/18.1 Safari/605.1.15"

    const val IPAD_USER_AGENT =
        "Mozilla/5.0 (iPad; CPU OS 18_1 like Mac OS X) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"

    private const val DESKTOP_FULL_VERSION = "131.0.6778.108"
    private const val DESKTOP_PLATFORM = "Windows"
    private const val DESKTOP_PLATFORM_VERSION = "15.0.0"
    private const val DESKTOP_ARCHITECTURE = "x86"
    private const val DESKTOP_BITNESS = 64
    private const val MILLIS_PER_SECOND = 1000.0
    private const val MAX_JSON_LENGTH = 8192
    private val CONTENT_DISPOSITION_UTF8 = Regex("""filename\*\s*=\s*UTF-8''([^;]+)""", RegexOption.IGNORE_CASE)
    private val CONTENT_DISPOSITION_PLAIN = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
    private val CONTROL_CHARS_REGEX = Regex("""[\u0000-\u001F\u007F]""")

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

  var seenBlobs = {};
  var MAX_SNIFF_BODY_BYTES = 262144;
  var NOISE_EXT_RE = /\.(jpg|jpeg|png|gif|webp|svg|ico|bmp|css|js|mjs|woff2?|ttf|otf|vtt|srt|ass|ssa|json|html?)(\?|#|$)/i;

  function postRaw(payload) {
    try {
      if (window.GyroSnifferBridge && typeof window.GyroSnifferBridge.postMessage === 'function') {
        window.GyroSnifferBridge.postMessage(JSON.stringify(payload));
      }
    } catch (e) {}
  }

  var lastPosterUrl = '';

  function findPagePoster() {
    try {
      var videos = document.querySelectorAll ? document.querySelectorAll('video[poster]') : [];
      for (var i = 0; i < videos.length; i++) {
        var p = videos[i].getAttribute('poster') || videos[i].poster || '';
        var absV = toAbsUrl(p);
        if (absV && (absV.indexOf('http://') === 0 || absV.indexOf('https://') === 0)) return absV;
      }
      var metas = [
        'meta[property="og:image"]',
        'meta[name="og:image"]',
        'meta[name="twitter:image"]',
        'meta[property="twitter:image"]',
        'link[rel="image_src"]'
      ];
      for (var m = 0; m < metas.length; m++) {
        var el = document.querySelector ? document.querySelector(metas[m]) : null;
        if (!el) continue;
        var val = el.getAttribute('content') || el.getAttribute('href') || '';
        var absM = toAbsUrl(val);
        if (absM && (absM.indexOf('http://') === 0 || absM.indexOf('https://') === 0)) return absM;
      }
    } catch (e) {}
    return '';
  }

  function emitPagePoster() {
    try {
      if (window !== window.top) return;
      var p = findPagePoster();
      if (p && p !== lastPosterUrl) {
        lastPosterUrl = p;
        postRaw({ source: 'PAGE_POSTER', url: p });
      }
    } catch (e) {}
  }

  function postCandidate(payload) {
    try {
      if (!payload || !payload.url) return;
      if (payload.url.indexOf('blob:') === 0) {
        if (!seenBlobs[payload.url]) {
          seenBlobs[payload.url] = true;
          postRaw({ source: 'DOM_BLOB', url: payload.url });
        }
        return;
      }
      var abs = toAbsUrl(payload.url);
      if (!abs || (abs.indexOf('http://') !== 0 && abs.indexOf('https://') !== 0)) return;
      payload.url = abs;
      if (!payload.posterUrl) {
        var pagePoster = findPagePoster();
        if (pagePoster) payload.posterUrl = pagePoster;
      }
      postRaw(payload);
    } catch (e) {}
  }

  function isAmbiguousMime(mime) {
    var clean = (mime || '').split(';')[0].trim().toLowerCase();
    if (clean === 'text/event-stream') return false;
    return clean === '' || clean === 'text/plain' || clean === 'application/octet-stream' ||
      clean === 'application/xml' || clean === 'text/xml';
  }

  function isExtM3uText(txt) {
    return typeof txt === 'string' && txt.slice(0, 64).replace(/^\s+/, '').indexOf('#EXTM3U') === 0;
  }

  function isDashMpdText(txt) {
    return typeof txt === 'string' && txt.slice(0, 256).indexOf('<MPD') >= 0;
  }

  function detectManifestMime(txt) {
    if (isExtM3uText(txt)) return 'application/vnd.apple.mpegurl';
    if (isDashMpdText(txt)) return 'application/dash+xml';
    return null;
  }

  function decodeBytesPrefix(chunks, total) {
    var out = '';
    var max = Math.min(total, 256);
    var count = 0;
    for (var i = 0; i < chunks.length && count < max; i++) {
      var chunk = chunks[i];
      for (var j = 0; j < chunk.length && count < max; j++) {
        out += String.fromCharCode(chunk[j]);
        count++;
      }
    }
    return out;
  }

  function sniffFetchBody(resp, finalUrl, len, disp) {
    if (!resp || typeof resp.clone !== 'function') return;
    var cloned;
    try { cloned = resp.clone(); } catch (e) { return; }
    var emit = function(resolvedMime) {
      if (!resolvedMime) return;
      postCandidate({
        source: 'JS_FETCH',
        url: finalUrl,
        mimeType: resolvedMime,
        contentLengthBytes: len,
        contentDisposition: disp || null
      });
    };
    if (cloned.body && typeof cloned.body.getReader === 'function') {
      var reader;
      try { reader = cloned.body.getReader(); } catch (e) { return; }
      var chunks = [];
      var total = 0;
      var step = function() {
        reader.read().then(function(res) {
          if (res && res.value && res.value.length) {
            chunks.push(res.value);
            total += res.value.length;
          }
          if (!res || res.done || total >= 256) {
            try { reader.cancel().catch(function() {}); } catch (e) {}
            emit(detectManifestMime(decodeBytesPrefix(chunks, total)));
            return;
          }
          step();
        }).catch(function() {
          try { reader.cancel().catch(function() {}); } catch (e) {}
        });
      };
      step();
      return;
    }
    if (len > 0 && len <= MAX_SNIFF_BODY_BYTES) {
      cloned.text().then(function(txt) {
        emit(detectManifestMime(txt));
      }).catch(function() {});
    }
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
          var disp = '';
          if (resp && resp.headers && typeof resp.headers.get === 'function') {
            mime = resp.headers.get('content-type') || '';
            len = parseLen(resp.headers.get('content-length'));
            disp = resp.headers.get('content-disposition') || '';
          }
          if (finalUrl) {
            postCandidate({
              source: 'JS_FETCH',
              url: finalUrl,
              mimeType: mime || null,
              contentLengthBytes: len,
              contentDisposition: disp || null
            });
            if (resp && resp.ok && isAmbiguousMime(mime) && !NOISE_EXT_RE.test(finalUrl) &&
                (len < 0 || len <= MAX_SNIFF_BODY_BYTES)) {
              sniffFetchBody(resp, finalUrl, len, disp);
            }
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
            var disp = '';
            try { mime = xhr.getResponseHeader('content-type') || ''; } catch (e) {}
            try { len = parseLen(xhr.getResponseHeader('content-length')); } catch (e) {}
            try { disp = xhr.getResponseHeader('content-disposition') || ''; } catch (e) {}
            if (finalUrl) {
              var resolvedMime = mime || null;
              if (xhr.status >= 200 && xhr.status < 300 && isAmbiguousMime(mime) &&
                  !NOISE_EXT_RE.test(finalUrl) && (len < 0 || len <= MAX_SNIFF_BODY_BYTES) &&
                  (xhr.responseType === '' || xhr.responseType === 'text')) {
                try {
                  var detected = detectManifestMime(xhr.responseText);
                  if (detected) {
                    resolvedMime = detected;
                  }
                } catch (e) {}
              }
              postCandidate({
                source: 'JS_XHR',
                url: finalUrl,
                mimeType: resolvedMime,
                contentLengthBytes: len,
                contentDisposition: disp || null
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
      if (el.loop && el.muted && dur > 0 && dur < 10000) return;
      var w = el.videoWidth || 0;
      var h = el.videoHeight || 0;
      var rawPoster = el.getAttribute('poster') || el.poster || '';
      var posterAbs = rawPoster ? toAbsUrl(rawPoster) : '';
      var poster = (posterAbs && (posterAbs.indexOf('http://') === 0 || posterAbs.indexOf('https://') === 0))
        ? posterAbs : (findPagePoster() || null);
      if (src) {
        postCandidate({
          source: 'DOM_VIDEO',
          url: src,
          durationMs: dur,
          width: w,
          height: h,
          posterUrl: poster
        });
      }
      var sources = el.querySelectorAll ? el.querySelectorAll('source[src]') : [];
      var activeAbs = src ? toAbsUrl(src) : '';
      for (var i = 0; i < sources.length; i++) {
        var s = sources[i];
        var sSrc = s.getAttribute('src') || '';
        var isCurrent = activeAbs && sSrc && toAbsUrl(sSrc) === activeAbs;
        var sizeAttr = parseInt(s.getAttribute('size') || s.getAttribute('data-res') || '', 10);
        var sw = isCurrent ? w : 0;
        var sh = isCurrent ? h : ((!isNaN(sizeAttr) && sizeAttr > 0) ? sizeAttr : 0);
        postCandidate({
          source: 'DOM_VIDEO',
          url: sSrc,
          mimeType: s.getAttribute('type') || null,
          durationMs: dur,
          width: sw,
          height: sh,
          posterUrl: poster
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
    emitPagePoster();
    var observer = new MutationObserver(function(mutations) {
      for (var i = 0; i < mutations.length; i++) {
        var m = mutations[i];
        if (m.type === 'attributes' && m.target) {
          var tag = (m.target.tagName || '').toLowerCase();
          if (tag === 'video') {
            inspectVideo(m.target);
            emitPagePoster();
          } else if (tag === 'source') {
            var s = m.target.getAttribute('src') || '';
            if (s) postCandidate({ source: 'DOM_VIDEO', url: s, mimeType: m.target.getAttribute('type') || null });
          }
        } else if (m.addedNodes) {
          for (var j = 0; j < m.addedNodes.length; j++) {
            var node = m.addedNodes[j];
            if (!node || node.nodeType !== 1) continue;
            var nTag = (node.tagName || '').toLowerCase();
            if (nTag === 'video') {
              inspectVideo(node);
              emitPagePoster();
            } else if (nTag === 'source') {
              var srcAttr = node.getAttribute('src') || '';
              if (srcAttr) postCandidate({ source: 'DOM_VIDEO', url: srcAttr, mimeType: node.getAttribute('type') || null });
            } else {
              scanDom(node);
            }
          }
        }
      }
    });
    observer.observe(target, { childList: true, subtree: true, attributes: true, attributeFilter: ['src', 'poster'] });

    document.addEventListener('loadedmetadata', function(e) {
      if (e && e.target && (e.target.tagName || '').toLowerCase() === 'video') inspectVideo(e.target);
    }, true);
    document.addEventListener('play', function(e) {
      if (e && e.target && (e.target.tagName || '').toLowerCase() === 'video') inspectVideo(e.target);
    }, true);
  }

  function hookSpaRouting() {
    try {
      if (window !== window.top || !window.history) return;
      var lastRouteKey = (window.location.origin || '') + (window.location.pathname || '') + (window.location.search || '') + (window.location.hash || '');
      var notifyIfChanged = function() {
        try {
          var nextKey = (window.location.origin || '') + (window.location.pathname || '') + (window.location.search || '') + (window.location.hash || '');
          if (nextKey && nextKey !== lastRouteKey) {
            lastRouteKey = nextKey;
            lastPosterUrl = '';
            postRaw({ source: 'SPA_ROUTE', url: window.location.href });
          }
        } catch (e) {}
      };
      if (typeof window.history.pushState === 'function') {
        var origPush = window.history.pushState;
        window.history.pushState = function() {
          var r = origPush.apply(this, arguments);
          notifyIfChanged();
          return r;
        };
      }
      if (typeof window.history.replaceState === 'function') {
        var origReplace = window.history.replaceState;
        window.history.replaceState = function() {
          var r = origReplace.apply(this, arguments);
          notifyIfChanged();
          return r;
        };
      }
      window.addEventListener('popstate', notifyIfChanged);
    } catch (e) {}
  }

  hookFetch();
  hookXhr();
  hookSpaRouting();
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

    fun resolveUserAgent(
        preset: BrowserUserAgentPreset,
        customUserAgent: String,
        defaultUserAgent: String,
    ): String = when (preset) {
        BrowserUserAgentPreset.DEFAULT -> defaultUserAgent
        BrowserUserAgentPreset.DESKTOP_CHROME -> DESKTOP_USER_AGENT
        BrowserUserAgentPreset.DESKTOP_SAFARI -> DESKTOP_SAFARI_USER_AGENT
        BrowserUserAgentPreset.IPAD -> IPAD_USER_AGENT
        BrowserUserAgentPreset.CUSTOM -> customUserAgent.trim().ifEmpty { defaultUserAgent }
    }

    fun applyUserAgent(
        webView: WebView,
        preset: BrowserUserAgentPreset,
        customUserAgent: String,
        defaultUserAgent: String,
        defaultMetadata: UserAgentMetadata?,
    ) {
        val settings = webView.settings
        settings.userAgentString = resolveUserAgent(preset, customUserAgent, defaultUserAgent)
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val targetMetadata = when (preset) {
                    BrowserUserAgentPreset.DEFAULT -> defaultMetadata
                    BrowserUserAgentPreset.DESKTOP_CHROME -> buildDesktopMetadata()
                    BrowserUserAgentPreset.DESKTOP_SAFARI -> buildSafariDesktopMetadata()
                    BrowserUserAgentPreset.IPAD -> buildIpadMetadata()
                    BrowserUserAgentPreset.CUSTOM -> defaultMetadata
                }
                if (targetMetadata != null) {
                    WebSettingsCompat.setUserAgentMetadata(settings, targetMetadata)
                }
            }
        } catch (_: Exception) {
            // UA string override remains active even if client hints override fails.
        }
    }

    fun applyDesktopMode(
        webView: WebView,
        enabled: Boolean,
        defaultUserAgent: String,
        defaultMetadata: UserAgentMetadata?,
    ) {
        applyUserAgent(
            webView = webView,
            preset = if (enabled) BrowserUserAgentPreset.DESKTOP_CHROME else BrowserUserAgentPreset.DEFAULT,
            customUserAgent = "",
            defaultUserAgent = defaultUserAgent,
            defaultMetadata = defaultMetadata,
        )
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

    private fun buildSafariDesktopMetadata(): UserAgentMetadata =
        UserAgentMetadata.Builder()
            .setMobile(false)
            .setPlatform("macOS")
            .setPlatformVersion("15.1.0")
            .setArchitecture("arm")
            .setBitness(DESKTOP_BITNESS)
            .setModel("")
            .setFullVersion("18.1")
            .build()

    private fun buildIpadMetadata(): UserAgentMetadata =
        UserAgentMetadata.Builder()
            .setMobile(false)
            .setPlatform("iOS")
            .setPlatformVersion("18.1.0")
            .setModel("iPad")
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

    internal fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = CONTENT_DISPOSITION_UTF8.find(header)?.groupValues?.getOrNull(1)?.trim()
        val decoded = if (!utf8Match.isNullOrEmpty()) {
            runCatching { URLDecoder.decode(utf8Match.replace("+", "%2B"), "UTF-8") }
                .getOrDefault(utf8Match)
        } else {
            CONTENT_DISPOSITION_PLAIN.find(header)?.groupValues?.getOrNull(1)?.trim()
        }
        return decoded
            ?.replace(CONTROL_CHARS_REGEX, "")
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }

    internal fun extractAcceptFallbackMime(acceptHeader: String?): String? {
        if (acceptHeader.isNullOrBlank()) return null
        val lower = acceptHeader.lowercase(Locale.ROOT)
        return when {
            lower.contains("mpegurl") -> "application/vnd.apple.mpegurl"
            lower.contains("dash+xml") -> "application/dash+xml"
            else -> null
        }
    }

    internal fun parseJsPayload(rawJson: String): SnifferJsPayload? {
        if (rawJson.isBlank() || rawJson.length > MAX_JSON_LENGTH) return null
        val obj = try {
            lenientJson.parseToJsonElement(rawJson).jsonObject
        } catch (_: Exception) {
            return null
        }
        val url = obj.stringOrNull("url")?.trim() ?: return null
        val rawSource = obj.stringOrNull("source")
        if (rawSource == "SPA_ROUTE" && isHttpUrl(url)) {
            return SnifferJsPayload(url = url, isRouteChanged = true)
        }
        if (rawSource == "PAGE_POSTER" && isHttpUrl(url)) {
            return SnifferJsPayload(url = url, posterUrl = url, isPagePoster = true)
        }
        if (rawSource == "DOM_BLOB" && url.startsWith("blob:", ignoreCase = true)) {
            return SnifferJsPayload(url = url, source = SniffedSource.DOM_VIDEO, isBlobHint = true)
        }
        if (!isHttpUrl(url)) return null

        val source = when (rawSource) {
            "JS_FETCH" -> SniffedSource.JS_FETCH
            "JS_XHR" -> SniffedSource.JS_XHR
            else -> SniffedSource.DOM_VIDEO
        }
        val mime = obj.stringOrNull("mimeType")?.trim()?.takeIf { it.isNotEmpty() }
        val length = obj.longOrDefault("contentLengthBytes", -1L).takeIf { it >= 0L } ?: -1L
        val duration = parseDurationMs(obj)
        val resolution = parseResolutionLabel(obj)
        val suggestedName = parseContentDispositionFilename(obj.stringOrNull("contentDisposition"))
            ?: obj.stringOrNull("suggestedFileName")?.trim()?.takeIf { it.isNotEmpty() }
        val posterUrl = obj.stringOrNull("posterUrl")?.trim()?.takeIf(::isHttpUrl)
        return SnifferJsPayload(
            url = url,
            mimeType = mime,
            contentLengthBytes = length,
            durationMs = duration,
            resolutionLabel = resolution,
            source = source,
            suggestedFileName = suggestedName,
            posterUrl = posterUrl,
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
