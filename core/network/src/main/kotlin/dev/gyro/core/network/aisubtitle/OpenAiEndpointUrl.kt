package dev.gyro.core.network.aisubtitle

import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 解析 OpenAI 兼容服务商的端点 URL：
 * - 若 baseUrl 仅包含主机名（如 `https://api.openai.com`），自动补全 `v1/`；
 * - 若已包含路径前缀（如 `https://api.openai.com/v1` 或 `https://api.groq.com/openai/v1`），
 *   则在其后直接追加 [endpointPath]。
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
