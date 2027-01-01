package dev.gyro.feature.settings.diagnostics

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.DiagnosticLogRepository
import dev.gyro.core.model.DiagnosticReport
import dev.gyro.core.model.GitHubIssueUrlBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val repository: DiagnosticLogRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DiagnosticsUiState())
    val uiState: StateFlow<DiagnosticsUiState> = _uiState.asStateFlow()

    private val _notices = MutableSharedFlow<DiagnosticsNotice>(extraBufferCapacity = 4)
    val notices: SharedFlow<DiagnosticsNotice> = _notices.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.verboseLogging.collect { enabled ->
                _uiState.update { it.copy(verboseLogging = enabled) }
            }
        }
        refreshReport()
    }

    fun refreshReport() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val report = repository.collectReport(includeSystemLogcat = _uiState.value.includeSystemLogcat)
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        report = report,
                        filteredLogs = filterLogs(report, state.filter),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                _uiState.update { it.copy(isLoading = false) }
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun setVerboseLogging(enabled: Boolean) {
        _uiState.update { it.copy(verboseLogging = enabled) }
        viewModelScope.launch {
            try {
                repository.setVerboseLogging(enabled)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun setIncludeSystemLogcat(enabled: Boolean) {
        _uiState.update { state ->
            val updatedReport = if (enabled) state.report else state.report.copy(systemLogs = "")
            state.copy(
                includeSystemLogcat = enabled,
                report = updatedReport,
                filteredLogs = filterLogs(updatedReport, state.filter),
            )
        }
        if (enabled) {
            refreshReport()
        }
    }

    fun setFilter(filter: DiagnosticLogFilter) {
        _uiState.update { state ->
            state.copy(
                filter = filter,
                filteredLogs = filterLogs(state.report, filter),
            )
        }
    }

    fun clearLogs() {
        repository.clearLogs()
        _notices.tryEmit(DiagnosticsNotice.Cleared)
        refreshReport()
    }

    fun exportToUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val fresh = repository.collectReport(includeSystemLogcat = _uiState.value.includeSystemLogcat)
                val bytes = repository.exportReportToUri(uri, fresh)
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        report = fresh,
                        filteredLogs = filterLogs(fresh, state.filter),
                    )
                }
                _notices.tryEmit(DiagnosticsNotice.ExportSuccess(bytes))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                _uiState.update { it.copy(isBusy = false) }
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun prepareCopyReport(onReady: (String) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val fresh = repository.collectReport(includeSystemLogcat = _uiState.value.includeSystemLogcat)
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        report = fresh,
                        filteredLogs = filterLogs(fresh, state.filter),
                    )
                }
                onReady(fresh.toExportText())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                _uiState.update { it.copy(isBusy = false) }
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun prepareShareFile(onReady: (File, DiagnosticReport) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val fresh = repository.collectReport(includeSystemLogcat = _uiState.value.includeSystemLogcat)
                val file = repository.prepareShareableLogFile(fresh)
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        report = fresh,
                        filteredLogs = filterLogs(fresh, state.filter),
                    )
                }
                onReady(file, fresh)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                _uiState.update { it.copy(isBusy = false) }
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun buildGitHubIssueUrl(): String =
        GitHubIssueUrlBuilder.buildBugReportUrl(_uiState.value.report)

    fun buildFeatureRequestUrl(): String =
        GitHubIssueUrlBuilder.buildFeatureRequestUrl()

    companion object {
        private val warnOrErrorRegex = Regex(
            """(?i)\b(?:E|W)/|^\+\s*\d+\.\d+s\s+[EW]\s|\b(?:error|warn|panic|fatal|failed|exception)\b""",
        )

        internal fun filterLogs(report: DiagnosticReport, filter: DiagnosticLogFilter): String =
            when (filter) {
                DiagnosticLogFilter.ALL -> report.previewLogs
                DiagnosticLogFilter.SYSTEM -> report.systemLogs
                DiagnosticLogFilter.WARN_ERROR -> report.combinedLogs
                    .lineSequence()
                    .filter { warnOrErrorRegex.containsMatchIn(it) }
                    .joinToString("\n")
                DiagnosticLogFilter.MPV -> report.engineLogs
                    .lineSequence()
                    .filter { it.contains("[mpv/", ignoreCase = true) || it.contains("mpv", ignoreCase = true) }
                    .joinToString("\n")
            }
    }
}
