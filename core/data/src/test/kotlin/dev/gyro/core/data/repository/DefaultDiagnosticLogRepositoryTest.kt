package dev.gyro.core.data.repository

import android.net.TestUri
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDiagnosticLogRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun collectReport_redactsLogsAndMpvConfAndWritesShareAndExportFiles() = runTest(testDispatcher) {
        val diagnosticsDir = tempFolder.newFolder("diagnostics")
        val exportTarget = File(tempFolder.root, "exported.txt")
        val settingsFlow = MutableStateFlow(UserSettings(renderBackend = RenderBackendMode.GPU_NEXT.persistedKey))
        val settingsRepo = java.lang.reflect.Proxy.newProxyInstance(
            SettingsRepository::class.java.classLoader,
            arrayOf(SettingsRepository::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getSettings" -> settingsFlow
                "getCurrentSettings" -> settingsFlow.value
                "setVerboseLogging" -> {
                    val enabled = args?.firstOrNull() as Boolean
                    val updated = settingsFlow.value.copy(verboseLogging = enabled)
                    settingsFlow.value = updated
                    updated
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as SettingsRepository
        val mpvConfigRepo = object : MpvConfigRepository {
            override val parsedOptions: Flow<Map<String, String>> = MutableStateFlow(emptyMap())
            override suspend fun loadConfig(): String =
                "http-header-fields=Authorization: Bearer supersecret\nscale=ewa_lanczos"
            override suspend fun saveConfig(content: String) {}
            override suspend fun resetToDefault(): String = ""
            override suspend fun getParsedOptions(): Map<String, String> = emptyMap()
        }
        val coreInfoProvider = object : EngineCoreInfoProvider {
            override val engineCoreInfo: StateFlow<EngineCoreInfo> =
                MutableStateFlow(EngineCoreInfo(mpvVersion = "0.42.0", activeRenderBackend = RenderBackendMode.GPU_NEXT))
            override val appVersionName: String = "1.0.5"
        }
        var verboseFlag = false
        var cleared = false
        val logProvider = object : EngineLogProvider {
            override fun getDiagnosticLogs(): String =
                "I/Engine: open https://user:pw@192.168.1.9:5244/video.mkv?token=secret123"
            override fun clearDiagnosticLogs() { cleared = true }
            override fun setVerboseLogging(enabled: Boolean) { verboseFlag = enabled }
            override fun getGpuRendererName(): String = "Adreno 840"
            override fun getLastMediaSummary(): String = "HEVC 3840x2160 HDR10"
        }
        val crashDir = tempFolder.newFolder("crash_diagnostics")
        val crashStore = CrashLogStore { File(crashDir, "last_crash.txt") }
        crashStore.recordCrash(
            threadName = "main",
            throwable = IllegalStateException("Crash on https://user:pw@192.168.1.9/demo.mkv"),
            timestampMs = 1_700_000_000_000L,
        )
        val repo = DefaultDiagnosticLogRepository(
            ioDispatcher = testDispatcher,
            settingsRepository = settingsRepo,
            mpvConfigRepository = mpvConfigRepo,
            engineCoreInfoProvider = coreInfoProvider,
            engineLogProvider = logProvider,
            crashLogStore = crashStore,
            clock = object : GyroClock {
                override fun nowEpochMs(): Long = 1_700_000_000_000L
                override fun uptimeMs(): Long = 10_000L
            },
            diagnosticsCacheDirProvider = { diagnosticsDir },
            openExportStream = { exportTarget.outputStream() },
            availableBytesProvider = { 2048L * 1024L * 1024L },
            historicalExitProvider = { afterMs ->
                if (afterMs == 0L) "=== System Exit Record ===\nReason: NATIVE CRASH" else ""
            },
        )

        val report = repo.collectReport(includeSystemLogcat = false)
        assertTrue(report.lastCrashLog.contains("IllegalStateException"))
        assertTrue(report.lastCrashLog.contains("NATIVE CRASH"))
        assertFalse(report.lastCrashLog.contains("pw"))
        assertTrue(report.combinedLogs.contains("=== Previous Crash ==="))
        assertEquals("1.0.5", report.environment.appVersionName)
        assertEquals("0.42.0", report.environment.mpvVersion)
        assertEquals(RenderBackendMode.GPU_NEXT, report.environment.activeBackend)
        assertFalse(report.engineLogs.contains("pw"))
        assertFalse(report.engineLogs.contains("secret123"))
        assertFalse(report.engineLogs.contains("192.168.1.9"))
        assertTrue(report.engineLogs.contains("<lan-ip>:5244/video.mkv"))
        assertFalse(report.environment.sanitizedMpvConfSummary.contains("supersecret"))
        assertTrue(report.environment.sanitizedMpvConfSummary.contains("scale=ewa_lanczos"))

        val shareFile = repo.prepareShareableLogFile(report)
        assertTrue(shareFile.isFile)
        assertTrue(shareFile.readText().contains("Adreno 840"))

        val written = repo.exportReportToUri(TestUri("file://${exportTarget.absolutePath}"), report)
        assertTrue(written > 0L)
        assertEquals(shareFile.readText(), exportTarget.readText())

        repo.setVerboseLogging(true)
        assertTrue(verboseFlag)
        assertTrue(repo.verboseLogging.first())
        assertEquals(2048L * 1024L * 1024L, report.environment.availableStorageBytes)
        repo.clearLogs()
        assertTrue(cleared)
        assertEquals("", crashStore.readLastCrash())
        assertTrue(crashStore.readLastExitClearedMs() == 1_700_000_000_000L)
        assertTrue(diagnosticsDir.listFiles().isNullOrEmpty())
    }
}
