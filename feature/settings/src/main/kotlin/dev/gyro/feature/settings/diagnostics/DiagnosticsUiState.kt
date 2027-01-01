package dev.gyro.feature.settings.diagnostics

import dev.gyro.core.model.DiagnosticReport

enum class DiagnosticLogFilter {
    ALL,
    WARN_ERROR,
    MPV,
    SYSTEM,
}

data class DiagnosticsUiState(
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val verboseLogging: Boolean = false,
    val includeSystemLogcat: Boolean = true,
    val filter: DiagnosticLogFilter = DiagnosticLogFilter.ALL,
    val report: DiagnosticReport = DiagnosticReport(),
    val filteredLogs: String = "",
)

sealed interface DiagnosticsNotice {
    data class ExportSuccess(val byteCount: Long) : DiagnosticsNotice
    data object Cleared : DiagnosticsNotice
    data class OperationFailed(val message: String) : DiagnosticsNotice
}
