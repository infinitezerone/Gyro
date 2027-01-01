package dev.gyro.core.data.repository

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import dev.gyro.core.model.LogRedactor
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Reads the most recent abnormal process exit (native crash, ANR, OOM, etc.) via Android 11+
 * [ActivityManager.getHistoricalProcessExitReasons] so non-JVM failures appear in diagnostics.
 */
internal object ProcessExitReasonReader {
    private const val MAX_RECORDS = 5
    private const val MAX_TRACE_BYTES = 8 * 1024
    private const val READ_BUFFER_BYTES = 2048

    fun readLatestAbnormalExit(context: Context, afterTimestampMs: Long): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return readLatestAbnormalExitApi30(context, afterTimestampMs)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun readLatestAbnormalExitApi30(context: Context, afterTimestampMs: Long): String = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return ""
        val reasons = am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_RECORDS)
        val candidate = reasons
            .asSequence()
            .filter { it.timestamp > afterTimestampMs && isAbnormalReason(it.reason) }
            .maxByOrNull { it.timestamp }
            ?: return ""

        val traceSnippet = runCatching {
            candidate.traceInputStream?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(READ_BUFFER_BYTES)
                while (out.size() < MAX_TRACE_BYTES) {
                    val remaining = MAX_TRACE_BYTES - out.size()
                    val read = stream.read(buf, 0, minOf(buf.size, remaining))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
                out.toString(Charsets.UTF_8.name()).trim()
            }.orEmpty()
        }.getOrDefault("")

        formatExitReasonSummary(
            reasonLabel = reasonName(candidate.reason),
            timestampMs = candidate.timestamp,
            description = candidate.description.orEmpty(),
            pssKb = candidate.pss,
            rssKb = candidate.rss,
            status = candidate.status,
            traceSnippet = traceSnippet,
        )
    }.getOrDefault("")

    @RequiresApi(Build.VERSION_CODES.R)
    internal fun isAbnormalReason(reason: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        -> true
        else -> false
    }

    @RequiresApi(Build.VERSION_CODES.R)
    internal fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH (Java/Kotlin)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION FAILURE"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW MEMORY (OOM)"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE RESOURCE USAGE"
        else -> "EXIT ($reason)"
    }

    internal fun formatExitReasonSummary(
        reasonLabel: String,
        timestampMs: Long,
        description: String,
        pssKb: Long,
        rssKb: Long,
        status: Int,
        traceSnippet: String,
    ): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val raw = buildString {
            appendLine("=== System Exit Record ===")
            appendLine("Reason: $reasonLabel (status=$status)")
            appendLine("Time: ${fmt.format(Date(timestampMs))}")
            if (pssKb > 0L || rssKb > 0L) {
                appendLine("Memory: PSS=${pssKb / 1024L} MB, RSS=${rssKb / 1024L} MB")
            }
            if (description.isNotBlank()) {
                appendLine("Description: ${description.trim()}")
            }
            if (traceSnippet.isNotBlank()) {
                appendLine("--- Trace (truncated) ---")
                append(traceSnippet.trimEnd())
            }
        }.trimEnd()
        return LogRedactor.redact(raw)
    }
}
