package dev.gyro.feature.browser

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.webkit.WebView
import java.io.File
import java.util.concurrent.Executors

private const val STATE_DIR_NAME = "browser_tab_states"
private const val MAX_STATE_BYTES = 2 * 1024 * 1024
private val SAFE_TAB_ID_PATTERN = Regex("""[^a-zA-Z0-9_-]""")

/**
 * Stores per-tab serialized [WebView] navigation bundles (`saveState` / `restoreState`) so
 * restored browser sessions keep their full back/forward history stack instead of only a URL.
 *
 * `WebView.saveState` must run on the main thread, while all file writes/deletes are serialized
 * onto a single background IO thread so disk work never blocks UI frames or races with clears.
 */
internal class BrowserTabStateStorage(
    private val stateDir: File,
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, STATE_DIR_NAME))

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "browser-tab-state-io").apply { isDaemon = true }
    }

    fun saveWebViewState(tabId: String, webView: WebView) {
        val bytes = captureWebViewState(webView) ?: return
        ioExecutor.execute { writeBytesLocked(tabId, bytes) }
    }

    fun restoreWebViewState(tabId: String, webView: WebView): Boolean = runCatching {
        val file = fileFor(tabId)
        if (!file.isFile || file.length() !in 1L..MAX_STATE_BYTES.toLong()) return false
        val bundle = unmarshalBundle(file.readBytes()) ?: return false
        webView.restoreState(bundle) != null
    }.getOrDefault(false)

    fun deleteTabState(tabId: String) {
        ioExecutor.execute {
            runCatching { fileFor(tabId).delete() }
        }
    }

    fun pruneTo(activeTabIds: Set<String>) {
        val allowed = activeTabIds.mapTo(HashSet()) { safeFileName(it) }
        ioExecutor.execute {
            runCatching {
                stateDir.listFiles()?.forEach { file ->
                    if (file.name !in allowed) file.delete()
                }
            }
        }
    }

    fun clearAll() {
        ioExecutor.execute {
            runCatching {
                stateDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun captureWebViewState(webView: WebView): ByteArray? = runCatching {
        val bundle = Bundle()
        if (webView.saveState(bundle) == null) return null
        val bytes = marshalBundle(bundle) ?: return null
        bytes.takeIf { it.isNotEmpty() && it.size <= MAX_STATE_BYTES }
    }.getOrNull()

    private fun writeBytesLocked(tabId: String, bytes: ByteArray) {
        runCatching {
            if (!stateDir.exists()) stateDir.mkdirs()
            val target = fileFor(tabId)
            val tmp = File(stateDir, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        }
    }

    private fun fileFor(tabId: String): File = File(stateDir, safeFileName(tabId))

    private fun safeFileName(tabId: String): String =
        "${tabId.replace(SAFE_TAB_ID_PATTERN, "_")}.bin"

    private fun marshalBundle(bundle: Bundle): ByteArray? {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    private fun unmarshalBundle(bytes: ByteArray): Bundle? {
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            parcel.readBundle(javaClass.classLoader)
        } finally {
            parcel.recycle()
        }
    }
}
