package dev.gyro.core.a2ui.remote

import dev.gyro.core.a2ui.v1.A2uiV1Translator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pulls A2UI messages from an agent endpoint and hands the renderer something it can parse.
 *
 * The wire format is JSONL: one protocol message per line. An agent may speak v1.0, which
 * `androidx.a2ui:1.0.0-alpha03` rejects outright, so every line goes through
 * [A2uiV1Translator] first; lines that are already v0.9.1 pass through untouched.
 *
 * The payload is *not* interpreted here — no component names are hard-coded. Whatever the
 * agent sends is rendered against the catalog, and anything outside it surfaces as an error
 * state on the surface rather than a crash.
 */
object A2uiRemoteFeed {

    suspend fun fetch(endpoint: String, defaultCatalogId: String): RemoteSurface =
        withContext(Dispatchers.IO) {
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
            }
            try {
                val code = connection.responseCode
                check(code in 200..299) { "agent endpoint returned HTTP $code" }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val translator = A2uiV1Translator(defaultCatalogId)
                val messages = mutableListOf<String>()
                val unsupported = mutableListOf<String>()
                body.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                    val translation = translator.translate(line)
                    messages += translation.messages
                    unsupported += translation.unsupported
                }
                RemoteSurface(messages = messages, unsupported = unsupported)
            } finally {
                connection.disconnect()
            }
        }

    private const val TIMEOUT_MS = 5_000
}

data class RemoteSurface(
    /** v0.9.1 messages, in wire order. */
    val messages: List<String>,
    /** Protocol features this renderer cannot honour; surfaced instead of silently dropped. */
    val unsupported: List<String>,
)
