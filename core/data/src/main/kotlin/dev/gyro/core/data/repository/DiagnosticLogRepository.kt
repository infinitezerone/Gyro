package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.DiagnosticReport
import java.io.File

interface DiagnosticLogRepository {
    suspend fun collectReport(includeSystemLogcat: Boolean = true): DiagnosticReport

    suspend fun exportReportToUri(uri: Uri, report: DiagnosticReport): Long

    suspend fun prepareShareableLogFile(report: DiagnosticReport): File

    fun setVerboseLogging(enabled: Boolean)

    fun clearLogs()
}
