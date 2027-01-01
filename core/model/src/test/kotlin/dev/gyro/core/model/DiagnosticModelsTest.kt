package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class DiagnosticModelsTest {

    @Test
    fun logRedactor_masksCredentialsTokensHeadersAndLanIps() {
        val raw = """
            Opening smb://alice:s3cr3t@192.168.1.42:445/Movies/demo.mkv
            URL: https://cdn.example.com/live.m3u8?token=abc123&sign=mysign9&expires=9999&quality=1080p&X-Amz-Signature=deadbeef&x-oss-security-token=osstok
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig
            http-header-fields=Cookie: session=xyz
            JSON: {"Authorization":"inline-secret-token"}
            Path: /storage/emulated/0/Movies/Private/movie.mkv
            IPv6: http://[fe80::1234:abcd]:8080/video.mp4
            Local proxy: http://127.0.0.1:18080/proxy
        """.trimIndent()

        val redacted = LogRedactor.redact(raw)

        assertFalse(redacted.contains("alice"))
        assertFalse(redacted.contains("s3cr3t"))
        assertFalse(redacted.contains("192.168.1.42"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("mysign9"))
        assertFalse(redacted.contains("9999"))
        assertFalse(redacted.contains("deadbeef"))
        assertFalse(redacted.contains("osstok"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(redacted.contains("session=xyz"))
        assertFalse(redacted.contains("inline-secret-token"))
        assertFalse(redacted.contains("Private/movie.mkv"))
        assertFalse(redacted.contains("fe80::1234:abcd"))
        assertTrue(redacted.contains("smb://***@<lan-ip>:445/Movies/demo.mkv"))
        assertTrue(redacted.contains("quality=1080p"))
        assertTrue(redacted.contains("http://127.0.0.1:18080/proxy"))
        assertTrue(redacted.contains("/storage/emulated/0/<redacted-path>"))
        assertTrue(redacted.contains("<lan-ipv6>"))
    }

    @Test
    fun gitHubIssueUrlBuilder_prefillsEnvironmentFieldsCleanly() {
        val report = DiagnosticReport(
            generatedAtIso = "2026-12-17T21:40:00Z",
            environment = DiagnosticEnvironment(
                appVersionName = "1.0.5",
                abi = "arm64-v8a",
                androidRelease = "15",
                sdkInt = 35,
                deviceLabel = "Pixel 9",
                mpvVersion = "0.42.0",
                configuredBackend = RenderBackendMode.GPU_NEXT,
                activeBackend = RenderBackendMode.GPU,
                hwdecMode = HwdecMode.HARDWARE_COPY,
                lastMediaSummary = "HEVC 2160p HDR10",
                availableStorageBytes = 512L * 1024L * 1024L,
            ),
            lastCrashLog = "IllegalStateException: boom",
            engineLogs = "+ 1.000s I/Engine: ready",
            systemLogs = "12:00:00.000 I/ActivityTaskManager: noisy line",
        )

        val url = GitHubIssueUrlBuilder.buildBugReportUrl(report)
        assertTrue(url.startsWith("${GitHubIssueUrlBuilder.NEW_ISSUE_BASE_URL}?"))

        val decoded = URLDecoder.decode(url, "UTF-8")
        assertTrue(decoded.contains("template=bug_report.yml"))
        assertTrue(decoded.contains("version=1.0.5 (arm64-v8a)"))
        assertTrue(decoded.contains("device=Pixel 9, Android 15 (API 35)"))
        assertTrue(decoded.contains("backend=gpu-next (libplacebo)"))
        assertTrue(decoded.contains("decode=Hardware (copy-back)"))
        assertTrue(decoded.contains("media-info=HEVC 2160p HDR10 | render fallback: gpu-next -> gpu"))
        assertFalse(decoded.contains("noisy line"))
        assertTrue(GitHubIssueUrlBuilder.buildFeatureRequestUrl().contains("template=feature_request.yml"))
        assertTrue(report.toExportText().contains("Available Storage: 512 MB"))
        assertTrue(report.previewLogs.contains("IllegalStateException: boom"))
        assertTrue(report.previewLogs.contains("+ 1.000s I/Engine: ready"))
        assertFalse(report.previewLogs.contains("noisy line"))
        assertTrue(report.combinedLogs.contains("noisy line"))
    }

    @Test
    fun diagnosticReport_toExportTextContainsMetadataAndLogs() {
        val report = DiagnosticReport(
            generatedAtIso = "2026-12-17T21:40:00Z",
            environment = DiagnosticEnvironment(
                appVersionName = "1.0.5",
                deviceLabel = "Test Phone",
                androidRelease = "14",
                mpvVersion = "0.42.0",
            ),
            engineLogs = "I/Gyro: ready",
        )

        val exported = report.toExportText()
        assertTrue(exported.contains("# Gyro Diagnostic Report"))
        assertTrue(exported.contains("App Version: 1.0.5"))
        assertTrue(exported.contains("mpv Version: 0.42.0"))
        assertTrue(exported.contains("I/Gyro: ready"))
        assertEquals("Test Phone, Android 14", report.environment.deviceAndOsLabel)
    }
}
