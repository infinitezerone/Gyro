package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.DiagnosticReport
import kotlinx.coroutines.flow.Flow
import java.io.File

interface DiagnosticLogRepository {
    val verboseLogging: Flow<Boolean>

    suspend fun collectReport(includeSystemLogcat: Boolean = true): DiagnosticReport

    suspend fun exportReportToUri(uri: Uri, report: DiagnosticReport): Long

    suspend fun prepareShareableLogFile(report: DiagnosticReport): File

    suspend fun setVerboseLogging(enabled: Boolean)

    fun clearLogs()
}
