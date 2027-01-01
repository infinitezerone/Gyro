package dev.gyro.feature.settings.diagnostics

import android.net.Uri
import dev.gyro.core.data.repository.DiagnosticLogRepository
import dev.gyro.core.model.DiagnosticEnvironment
import dev.gyro.core.model.DiagnosticReport
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.testing.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(testDispatcher)

    @Test
    fun loadsReportFiltersCoreLogsPersistsVerboseAndBuildsIssueUrl() = runTest(testDispatcher) {
        val sampleLogs = """
            +   1.000s I [mpv/cplayer] Playing demo.mkv
            +   1.500s W [mpv/ffmpeg] Slow reconnect
            12:00:00.000 E/Playback: Codec error
        """.trimIndent()
        val systemLogcat = "04-20 12:00:00.000 I/Choreographer: Skipped 30 frames"
        val verboseFlow = MutableStateFlow(false)
        var cleared = false
        var collectCount = 0
        val fakeRepo = object : DiagnosticLogRepository {
            override val verboseLogging: Flow<Boolean> = verboseFlow

            override suspend fun collectReport(includeSystemLogcat: Boolean): DiagnosticReport {
                collectCount += 1
                return DiagnosticReport(
                    generatedAtIso = "2026-12-17T21:40:00Z",
                    environment = DiagnosticEnvironment(
                        appVersionName = "1.0.5",
                        deviceLabel = "Pixel 9",
                        androidRelease = "15",
                        mpvVersion = "0.42.0",
                        configuredBackend = RenderBackendMode.GPU_NEXT,
                        activeBackend = RenderBackendMode.GPU,
                        hwdecMode = HwdecMode.HARDWARE_DIRECT,
                    ),
                    engineLogs = if (cleared) "" else sampleLogs,
                    systemLogs = if (includeSystemLogcat) systemLogcat else "",
                )
            }

            override suspend fun exportReportToUri(uri: Uri, report: DiagnosticReport): Long = 42L
            override suspend fun prepareShareableLogFile(report: DiagnosticReport): File = File("dummy.txt")
            override suspend fun setVerboseLogging(enabled: Boolean) { verboseFlow.value = enabled }
            override fun clearLogs() { cleared = true }
        }

        val vm = DiagnosticsViewModel(fakeRepo)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.filteredLogs.contains("Playing demo.mkv"))
        assertFalse(vm.uiState.value.filteredLogs.contains("Choreographer"))

        vm.setFilter(DiagnosticLogFilter.WARN_ERROR)
        assertFalse(vm.uiState.value.filteredLogs.contains("Playing demo.mkv"))
        assertTrue(vm.uiState.value.filteredLogs.contains("Slow reconnect"))
        assertTrue(vm.uiState.value.filteredLogs.contains("Codec error"))

        vm.setFilter(DiagnosticLogFilter.MPV)
        assertTrue(vm.uiState.value.filteredLogs.contains("[mpv/cplayer]"))
        assertFalse(vm.uiState.value.filteredLogs.contains("Codec error"))

        vm.setFilter(DiagnosticLogFilter.SYSTEM)
        assertTrue(vm.uiState.value.filteredLogs.contains("Choreographer"))
        assertFalse(vm.uiState.value.filteredLogs.contains("Playing demo.mkv"))

        val collectsBeforeToggle = collectCount
        vm.setVerboseLogging(true)
        vm.setIncludeSystemLogcat(false)
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.filteredLogs)
        vm.setIncludeSystemLogcat(true)
        advanceUntilIdle()
        assertTrue(verboseFlow.value)
        assertTrue(vm.uiState.value.verboseLogging)
        assertTrue(vm.uiState.value.includeSystemLogcat)
        assertEquals(collectsBeforeToggle + 1, collectCount)
        assertTrue(vm.uiState.value.filteredLogs.contains("Choreographer"))

        val url = vm.buildGitHubIssueUrl()
        assertTrue(url.contains("template=bug_report.yml"))
        assertTrue(url.contains("version=1.0.5"))
        assertTrue(url.contains("device="))
        assertTrue(url.contains("backend=gpu-next"))
        assertTrue(url.contains("decode=Hardware"))
        assertTrue(vm.buildFeatureRequestUrl().contains("template=feature_request.yml"))

        vm.setFilter(DiagnosticLogFilter.ALL)
        vm.clearLogs()
        advanceUntilIdle()
        assertTrue(cleared)
        assertTrue(vm.uiState.value.filteredLogs.isBlank())
    }
}
