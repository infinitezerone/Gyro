package dev.gyro.core.model

import java.net.URLEncoder

/**
 * Device, build, and playback engine metadata included in diagnostic exports and bug reports.
 */
data class DiagnosticEnvironment(
    val appVersionName: String = "",
    val androidRelease: String = "",
    val sdkInt: Int = 0,
    val deviceLabel: String = "",
    val abi: String = "",
    val mpvVersion: String = "",
    val configuredBackend: RenderBackendMode = RenderBackendMode.GPU,
    val activeBackend: RenderBackendMode = RenderBackendMode.GPU,
    val hwdecMode: HwdecMode = HwdecMode.HARDWARE_DIRECT,
    val gpuRenderer: String = "",
    val lastMediaSummary: String = "",
    val sanitizedMpvConfSummary: String = "",
    val availableStorageBytes: Long = -1L,
) {
    val deviceAndOsLabel: String
        get() = listOfNotNull(
            deviceLabel.takeIf { it.isNotBlank() },
            androidRelease.takeIf { it.isNotBlank() }?.let { rel ->
                if (sdkInt > 0) "Android $rel (API $sdkInt)" else "Android $rel"
            },
        ).joinToString(", ")
}

/**
 * Complete redacted diagnostic snapshot ready for viewing, file export, or issue reporting.
 */
data class DiagnosticReport(
    val generatedAtIso: String = "",
    val environment: DiagnosticEnvironment = DiagnosticEnvironment(),
    val lastCrashLog: String = "",
    val engineLogs: String = "",
    val systemLogs: String = "",
) {
    /** Concise engine logs (plus any previous crash header) shown in the on-device preview. */
    val previewLogs: String
        get() = buildString {
            if (lastCrashLog.isNotBlank()) {
                appendLine("=== Previous Crash ===")
                appendLine(lastCrashLog.trimEnd())
            }
            if (engineLogs.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                append(engineLogs.trimEnd())
            }
        }.trimEnd()

    val combinedLogs: String
        get() = buildString {
            if (lastCrashLog.isNotBlank()) {
                appendLine("=== Previous Crash ===")
                appendLine(lastCrashLog.trimEnd())
            }
            if (engineLogs.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                appendLine(engineLogs.trimEnd())
            }
            if (systemLogs.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                appendLine("=== System Logcat (Current Process) ===")
                append(systemLogs.trimEnd())
            }
        }.trimEnd()

    val totalLineCount: Int
        get() = combinedLogs.lineSequence().count { it.isNotBlank() }

    fun toExportText(): String = buildString {
        appendLine("# Gyro Diagnostic Report")
        if (generatedAtIso.isNotBlank()) {
            appendLine("Generated: $generatedAtIso")
        }
        appendLine("App Version: ${environment.appVersionName.ifBlank { "unknown" }}")
        appendLine("Device: ${environment.deviceAndOsLabel.ifBlank { "unknown" }}")
        if (environment.abi.isNotBlank()) {
            appendLine("ABI: ${environment.abi}")
        }
        appendLine("mpv Version: ${environment.mpvVersion.ifBlank { "unknown" }}")
        appendLine(
            "Render Backend: configured=${environment.configuredBackend.persistedKey}, " +
                "active=${environment.activeBackend.persistedKey}",
        )
        appendLine("Hwdec Mode: ${environment.hwdecMode.persistedKey}")
        if (environment.gpuRenderer.isNotBlank()) {
            appendLine("GPU Renderer: ${environment.gpuRenderer}")
        }
        if (environment.lastMediaSummary.isNotBlank()) {
            appendLine("Last Media: ${environment.lastMediaSummary}")
        }
        if (environment.availableStorageBytes >= 0L) {
            val freeMb = environment.availableStorageBytes / (1024L * 1024L)
            appendLine("Available Storage: ${freeMb} MB")
        }
        if (environment.sanitizedMpvConfSummary.isNotBlank()) {
            appendLine()
            appendLine("=== mpv.conf (Redacted) ===")
            appendLine(environment.sanitizedMpvConfSummary.trimEnd())
        }
        appendLine()
        val logs = combinedLogs
        if (logs.isNotBlank()) {
            appendLine(logs)
        } else {
            appendLine("(No diagnostic logs captured in this session)")
        }
    }.trimEnd() + "\n"
}

/**
 * Redacts credentials, tokens, authorization headers, and private LAN IPs from diagnostic text.
 */
object LogRedactor {
    private val urlUserInfoRegex = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://)([^\s/@:]+(?::[^\s/@]*)?)@""")
    private val sensitiveQueryRegex = Regex(
        """([?&](?:token|access_token|auth|key|api_key|apikey|secret|password|passwd|sig|signature|sign|expires|jwt|x-amz-[^=&\s]+|x-oss-[^=&\s]+|x-cos-[^=&\s]+|x-goog-[^=&\s]+)=)([^&\s#]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val headerLineRegex = Regex(
        """(?im)^(\s*(?:Authorization|Proxy-Authorization|Cookie|Set-Cookie|X-Api-Key)\s*[:=]\s*)(.+)$""",
    )
    private val inlineHeaderRegex = Regex(
        """(?i)(\b(?:Authorization|Proxy-Authorization|Cookie|Set-Cookie|X-Api-Key)["']?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\r\n,;]+)""",
    )
    private val mpvHeaderFieldsRegex = Regex(
        """(?i)(http-header-fields\s*=\s*)([^\r\n]+)""",
    )
    private val bearerRegex = Regex("""(?i)(Bearer\s+)[A-Za-z0-9._~+/=-]+""")
    private val keySecretRegex = Regex(
        """(?i)(\b(?:password|passwd|passphrase|api[_-]?key|client_secret|access_token|refresh_token)\s*[:=]\s*)([^\s,;'"`]+)""",
    )
    private val privateLanIpRegex = Regex(
        """\b(?:192\.168\.\d{1,3}\.\d{1,3}|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[0-1])\.\d{1,3}\.\d{1,3})\b""",
    )
    private val privateIpv6Regex = Regex(
        """(?i)\b(?:fe80|fc[0-9a-f]{2}|fd[0-9a-f]{2}):[0-9a-f:]+""",
    )
    private val localStoragePathRegex = Regex(
        """(/(?:storage/emulated|data/user)/\d+/)[^\s"'\r\n]+""",
    )

    fun redact(raw: String): String {
        if (raw.isEmpty()) return ""
        var out = raw
        out = urlUserInfoRegex.replace(out) { m -> "${m.groupValues[1]}***@" }
        out = sensitiveQueryRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>" }
        out = headerLineRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>" }
        out = mpvHeaderFieldsRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>" }
        out = inlineHeaderRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>" }
        out = bearerRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>" }
        out = keySecretRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>" }
        out = privateLanIpRegex.replace(out, "<lan-ip>")
        out = privateIpv6Regex.replace(out, "<lan-ipv6>")
        out = localStoragePathRegex.replace(out) { m -> "${m.groupValues[1]}<redacted-path>" }
        return out
    }
}

/**
 * Builds pre-filled GitHub issue URLs carrying redacted environment metadata.
 * Log files are exported or shared separately rather than stuffed into query parameters.
 */
object GitHubIssueUrlBuilder {
    const val NEW_ISSUE_BASE_URL = "https://github.com/infinitezerone/Gyro/issues/new"
    private const val BUG_TEMPLATE_NAME = "bug_report.yml"
    private const val FEATURE_TEMPLATE_NAME = "feature_request.yml"

    fun buildBugReportUrl(report: DiagnosticReport): String {
        val env = report.environment
        val versionValue = buildString {
            append(env.appVersionName.ifBlank { "unknown" })
            if (env.abi.isNotBlank()) append(" (${env.abi})")
        }
        val mediaParts = buildList {
            if (env.lastMediaSummary.isNotBlank()) add(env.lastMediaSummary)
            if (env.configuredBackend != env.activeBackend) {
                add("render fallback: ${env.configuredBackend.persistedKey} -> ${env.activeBackend.persistedKey}")
            }
        }
        val params = linkedMapOf(
            "template" to BUG_TEMPLATE_NAME,
            "version" to versionValue,
            "device" to env.deviceAndOsLabel.ifBlank { "unknown" },
            "backend" to mapBackendOption(env),
            "decode" to mapDecodeOption(env.hwdecMode),
        )
        if (mediaParts.isNotEmpty()) {
            params["media-info"] = mediaParts.joinToString(" | ")
        }
        return "$NEW_ISSUE_BASE_URL?${encodeQuery(params)}"
    }

    fun buildFeatureRequestUrl(): String =
        "$NEW_ISSUE_BASE_URL?${encodeQuery(mapOf("template" to FEATURE_TEMPLATE_NAME))}"

    private fun mapBackendOption(env: DiagnosticEnvironment): String =
        when (env.configuredBackend) {
            RenderBackendMode.GPU_NEXT -> "gpu-next (libplacebo)"
            RenderBackendMode.GPU -> "gpu"
        }

    private fun mapDecodeOption(mode: HwdecMode): String =
        when (mode) {
            HwdecMode.HARDWARE_DIRECT -> "Hardware (zero-copy)"
            HwdecMode.HARDWARE_COPY -> "Hardware (copy-back)"
            HwdecMode.SOFTWARE -> "Software"
        }

    private fun encodeQuery(params: Map<String, String>): String =
        params.entries.joinToString("&") { (k, v) ->
            "${encodeValue(k)}=${encodeValue(v)}"
        }

    private fun encodeValue(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
