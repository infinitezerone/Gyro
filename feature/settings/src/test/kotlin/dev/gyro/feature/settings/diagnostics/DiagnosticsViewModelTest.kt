package dev.gyro.feature.settings.diagnostics

import android.net.Uri
import dev.gyro.core.data.repository.DiagnosticLogRepository
import dev.gyro.core.model.DiagnosticEnvironment
import dev.gyro.core.model.DiagnosticReport
import dev.gyro.core.model.IssueSourceCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsReportFiltersLogsAndBuildsIssueUrl() = runTest(testDispatcher) {
        val sampleLogs = """
            +   1.000s I [mpv/cplayer] Playing demo.mkv
            +   1.500s W [mpv/ffmpeg] Slow reconnect
            12:00:00.000 E/Playback: Codec error
        """.trimIndent()
        var verboseState = false
        var cleared = false
        val fakeRepo = object : DiagnosticLogRepository {
            override suspend fun collectReport(includeSystemLogcat: Boolean): DiagnosticReport =
                DiagnosticReport(
                    generatedAtIso = "2026-12-17T21:40:00Z",
                    environment = DiagnosticEnvironment(
                        appVersionName = "1.0.5",
                        deviceLabel = "Pixel 9",
                        androidRelease = "15",
                        mpvVersion = "0.42.0",
                    ),
                    engineLogs = if (cleared) "" else sampleLogs,
                )

            override suspend fun exportReportToUri(uri: Uri, report: DiagnosticReport): Long = 42L
            override suspend fun prepareShareableLogFile(report: DiagnosticReport): File = File("dummy.txt")
            override fun setVerboseLogging(enabled: Boolean) { verboseState = enabled }
            override fun clearLogs() { cleared = true }
        }

        val vm = DiagnosticsViewModel(fakeRepo)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.filteredLogs.contains("Playing demo.mkv"))

        vm.setFilter(DiagnosticLogFilter.WARN_ERROR)
        assertFalse(vm.uiState.value.filteredLogs.contains("Playing demo.mkv"))
        assertTrue(vm.uiState.value.filteredLogs.contains("Slow reconnect"))
        assertTrue(vm.uiState.value.filteredLogs.contains("Codec error"))

        vm.setFilter(DiagnosticLogFilter.MPV)
        assertTrue(vm.uiState.value.filteredLogs.contains("[mpv/cplayer]"))
        assertFalse(vm.uiState.value.filteredLogs.contains("Codec error"))

        vm.setVerboseLogging(true)
        advanceUntilIdle()
        assertTrue(verboseState)
        assertTrue(vm.uiState.value.verboseLogging)

        vm.updateIssueTitle("Seek freeze")
        vm.updateIssueSource(IssueSourceCategory.SMB)
        val url = vm.buildGitHubIssueUrl()
        assertTrue(url.contains("source=SMB"))
        assertTrue(url.contains("Seek%20freeze"))

        vm.clearLogs()
        advanceUntilIdle()
        assertTrue(cleared)
        assertTrue(vm.uiState.value.filteredLogs.isBlank())
    }
}
