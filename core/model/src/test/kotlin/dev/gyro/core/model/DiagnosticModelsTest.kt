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
            URL: https://cdn.example.com/live.m3u8?token=abc123&quality=1080p&X-Amz-Signature=deadbeef
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig
            http-header-fields=Cookie: session=xyz
            Local proxy: http://127.0.0.1:18080/proxy
        """.trimIndent()

        val redacted = LogRedactor.redact(raw)

        assertFalse(redacted.contains("alice"))
        assertFalse(redacted.contains("s3cr3t"))
        assertFalse(redacted.contains("192.168.1.42"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("deadbeef"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(redacted.contains("session=xyz"))
        assertTrue(redacted.contains("smb://***@<lan-ip>:445/Movies/demo.mkv"))
        assertTrue(redacted.contains("quality=1080p"))
        assertTrue(redacted.contains("http://127.0.0.1:18080/proxy"))
    }

    @Test
    fun gitHubIssueUrlBuilder_prefillsTemplateFieldsAndBoundsLogs() {
        val longLogs = (1..400).joinToString("\n") { "line-$it sample diagnostic payload message" }
        val report = DiagnosticReport(
            generatedAtIso = "2026-12-17T21:40:00Z",
            environment = DiagnosticEnvironment(
                appVersionName = "1.0.5",
                androidRelease = "15",
                sdkInt = 35,
                deviceLabel = "Pixel 9",
                mpvVersion = "0.42.0",
                configuredBackend = RenderBackendMode.GPU_NEXT,
                hwdecMode = HwdecMode.HARDWARE_COPY,
                lastMediaSummary = "HEVC 2160p HDR10",
            ),
            engineLogs = longLogs,
        )
        val draft = IssueReportDraft(
            title = "Black screen on seek",
            sourceCategory = IssueSourceCategory.WEBDAV,
            stepsToReproduce = "1. Open file\n2. Seek",
            expectedVsActual = "Expected video, got black frame",
            includeLogs = true,
        )

        val url = GitHubIssueUrlBuilder.buildBugReportUrl(draft, report)
        assertTrue(url.startsWith("${GitHubIssueUrlBuilder.NEW_ISSUE_BASE_URL}?"))
        assertTrue("URL should stay safely bounded, got ${url.length}", url.length <= 5700)

        val decoded = URLDecoder.decode(url, "UTF-8")
        assertTrue(decoded.contains("template=bug_report.yml"))
        assertTrue(decoded.contains("title=[Bug] Black screen on seek"))
        assertTrue(decoded.contains("version=1.0.5"))
        assertTrue(decoded.contains("device=Pixel 9, Android 15 (API 35)"))
        assertTrue(decoded.contains("source=WebDAV"))
        assertTrue(decoded.contains("backend=gpu-next (libplacebo)"))
        assertTrue(decoded.contains("decode=Hardware (copy-back)"))
        assertTrue(decoded.contains("media-info=HEVC 2160p HDR10"))
        assertTrue(decoded.contains("line-400"))
        assertFalse(decoded.contains("line-1 sample"))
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
