package dev.gyro.feature.browser

import android.webkit.WebView

/**
 * Active read-only rescan triggered after navigation, BFCache restores, and reloads so media
 * URLs already present in the DOM or PerformanceResourceTiming buffer are re-ingested without
 * caching full per-page sniffer state across history entries.
 */
internal object BrowserSnifferRescan {

    private const val RESCAN_SCRIPT: String = """
(function() {
  var bridge = window.GyroSnifferBridge;
  if (!bridge || typeof bridge.postMessage !== 'function') return;

  var MEDIA_RE = /\.(m3u8|mp4|m4v|webm|mkv|flv|mov|avi|mpd)(\?|#|$)/i;
  var NOISE_RE = /\.(jpg|jpeg|png|gif|webp|svg|ico|bmp|css|js|mjs|woff2?|ttf|otf|vtt|srt|ass|ssa|json|html?)(\?|#|$)/i;
  var seen = {};

  function post(payload) {
    try {
      bridge.postMessage(JSON.stringify(payload));
    } catch (e) {}
  }

  function toAbs(raw) {
    if (!raw || typeof raw !== 'string') return '';
    try {
      return new URL(raw, window.location.href).href;
    } catch (e) {
      return raw;
    }
  }

  function emitUrl(rawUrl, source, extra) {
    var abs = toAbs(rawUrl);
    if (!abs || seen[abs]) return;
    if (abs.indexOf('blob:') === 0) {
      seen[abs] = true;
      post({ source: 'DOM_BLOB', url: abs });
      return;
    }
    if (abs.indexOf('http://') !== 0 && abs.indexOf('https://') !== 0) return;
    if (NOISE_RE.test(abs)) return;
    seen[abs] = true;
    var payload = { source: source, url: abs };
    if (extra) {
      if (extra.mimeType) payload.mimeType = extra.mimeType;
      if (extra.durationSec > 0) payload.durationSec = extra.durationSec;
      if (extra.resolutionLabel) payload.resolutionLabel = extra.resolutionLabel;
      if (extra.posterUrl) payload.posterUrl = extra.posterUrl;
    }
    post(payload);
  }

  try {
    var videos = document.querySelectorAll ? document.querySelectorAll('video') : [];
    for (var i = 0; i < videos.length; i++) {
      var v = videos[i];
      var extra = {
        durationSec: (isFinite(v.duration) && v.duration > 0) ? v.duration : 0,
        resolutionLabel: (v.videoWidth > 0 && v.videoHeight > 0) ? (v.videoWidth + 'x' + v.videoHeight) : null,
        posterUrl: v.poster ? toAbs(v.poster) : null
      };
      if (v.currentSrc) emitUrl(v.currentSrc, 'DOM_VIDEO', extra);
      if (v.src) emitUrl(v.src, 'DOM_VIDEO', extra);
      var sources = v.querySelectorAll ? v.querySelectorAll('source') : [];
      for (var j = 0; j < sources.length; j++) {
        var s = sources[j];
        var sSrc = s.getAttribute('src') || s.src || '';
        if (sSrc) emitUrl(sSrc, 'DOM_VIDEO', { mimeType: s.getAttribute('type') || null, posterUrl: extra.posterUrl });
      }
    }
  } catch (e) {}

  try {
    if (window.performance && typeof window.performance.getEntriesByType === 'function') {
      var entries = window.performance.getEntriesByType('resource') || [];
      for (var k = 0; k < entries.length; k++) {
        var name = entries[k] && entries[k].name;
        if (name && MEDIA_RE.test(name) && !NOISE_RE.test(name)) {
          emitUrl(name, 'JS_FETCH', null);
        }
      }
    }
  } catch (e) {}
})();
"""

    fun trigger(webView: WebView?) {
        if (webView == null) return
        try {
            webView.evaluateJavascript(RESCAN_SCRIPT, null)
        } catch (_: Exception) {
            // Safe no-op if WebView is already tearing down.
        }
    }
}
