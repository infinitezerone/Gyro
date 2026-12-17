package dev.gyro.feature.settings.diagnostics

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.DiagnosticLogRepository
import dev.gyro.core.model.DiagnosticReport
import dev.gyro.core.model.GitHubIssueUrlBuilder
import dev.gyro.core.model.IssueSourceCategory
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
                        filteredLogs = filterLogs(report.combinedLogs, state.filter),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _uiState.update { it.copy(isLoading = false) }
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun setVerboseLogging(enabled: Boolean) {
        _uiState.update { it.copy(verboseLogging = enabled) }
        repository.setVerboseLogging(enabled)
        refreshReport()
    }

    fun setIncludeSystemLogcat(enabled: Boolean) {
        _uiState.update { it.copy(includeSystemLogcat = enabled) }
        refreshReport()
    }

    fun setFilter(filter: DiagnosticLogFilter) {
        _uiState.update { state ->
            state.copy(
                filter = filter,
                filteredLogs = filterLogs(state.report.combinedLogs, filter),
            )
        }
    }

    fun updateIssueTitle(title: String) {
        _uiState.update { it.copy(draft = it.draft.copy(title = title)) }
    }

    fun updateIssueSource(source: IssueSourceCategory) {
        _uiState.update { it.copy(draft = it.draft.copy(sourceCategory = source)) }
    }

    fun updateSteps(steps: String) {
        _uiState.update { it.copy(draft = it.draft.copy(stepsToReproduce = steps)) }
    }

    fun updateExpectedVsActual(text: String) {
        _uiState.update { it.copy(draft = it.draft.copy(expectedVsActual = text)) }
    }

    fun setIncludeLogsInIssue(include: Boolean) {
        _uiState.update { it.copy(draft = it.draft.copy(includeLogs = include)) }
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
                        filteredLogs = filterLogs(fresh.combinedLogs, state.filter),
                    )
                }
                _notices.tryEmit(DiagnosticsNotice.ExportSuccess(bytes))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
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
                        filteredLogs = filterLogs(fresh.combinedLogs, state.filter),
                    )
                }
                onReady(file, fresh)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _uiState.update { it.copy(isBusy = false) }
                _notices.tryEmit(DiagnosticsNotice.OperationFailed(t.message.orEmpty()))
            }
        }
    }

    fun buildGitHubIssueUrl(): String {
        val state = _uiState.value
        return GitHubIssueUrlBuilder.buildBugReportUrl(state.draft, state.report)
    }

    companion object {
        private val warnOrErrorRegex = Regex("""(?i)\b(?:E|W)/|^\+\s*\d+\.\d+s\s+[EW]\s|\b(?:error|warn|panic|fatal|failed|exception)\b""")

        internal fun filterLogs(raw: String, filter: DiagnosticLogFilter): String {
            if (raw.isBlank() || filter == DiagnosticLogFilter.ALL) return raw
            return raw.lineSequence()
                .filter { line ->
                    when (filter) {
                        DiagnosticLogFilter.ALL -> true
                        DiagnosticLogFilter.WARN_ERROR -> warnOrErrorRegex.containsMatchIn(line)
                        DiagnosticLogFilter.MPV -> line.contains("[mpv/", ignoreCase = true) ||
                            line.contains("mpv", ignoreCase = true)
                    }
                }
                .joinToString("\n")
        }
    }
}
