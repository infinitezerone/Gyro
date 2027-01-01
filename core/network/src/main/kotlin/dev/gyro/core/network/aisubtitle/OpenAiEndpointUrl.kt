package dev.gyro.core.network.aisubtitle

import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Parses the endpoint URL of OpenAI-compatible providers:
 * - if baseUrl contains only the host (e.g. `https://api.openai.com`), appends `v1/`;
 * - if it already has a path prefix (e.g. `https://api.openai.com/v1` or `https://api.groq.com/openai/v1`),
 *   appends [endpointPath] directly.
 */
internal fun resolveOpenAiEndpoint(
    baseUrl: String,
    endpointPath: String,
): HttpUrl {
    val trimmed = baseUrl.trim().trimEnd('/')
    val parsed = trimmed.toHttpUrlOrNull()
        ?: throw IOException("Invalid OpenAI base URL: $baseUrl")

    val builder = parsed.newBuilder()
    val hasNonEmptyPath = parsed.pathSegments.any { it.isNotEmpty() }
    if (!hasNonEmptyPath) {
        builder.addPathSegment("v1")
    }
    builder.addPathSegments(endpointPath.trimStart('/'))
    return builder.build()
}
