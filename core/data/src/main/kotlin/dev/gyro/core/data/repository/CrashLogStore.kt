package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.model.LogRedactor
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records the latest uncaught JVM exception into `filesDir/diagnostics/last_crash.txt` so
 * diagnostic exports and bug reports after a crash restart still retain the stack trace.
 */
@Singleton
class CrashLogStore internal constructor(
    private val crashFileProvider: () -> File,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        crashFileProvider = { File(File(context.filesDir, DIR_NAME), FILE_NAME) },
    )

    fun readLastCrash(): String = runCatching {
        val file = crashFileProvider()
        if (!file.isFile) return@runCatching ""
        LogRedactor.redact(file.readText(Charsets.UTF_8).trimEnd())
    }.getOrDefault("")

    fun clear() {
        runCatching {
            val file = crashFileProvider()
            if (file.exists()) {
                file.delete()
            }
        }
    }

    fun readLastExitClearedMs(): Long = runCatching {
        val file = exitClearedMarkerFile()
        if (!file.isFile) return@runCatching 0L
        file.readText(Charsets.UTF_8).trim().toLongOrNull() ?: 0L
    }.getOrDefault(0L)

    fun markExitCleared(timestampMs: Long) {
        runCatching {
            val file = exitClearedMarkerFile()
            file.parentFile?.mkdirs()
            file.writeText(timestampMs.toString(), Charsets.UTF_8)
        }
    }

    private fun exitClearedMarkerFile(): File =
        File(crashFileProvider().parentFile, EXIT_CLEARED_FILE_NAME)

    internal fun recordCrash(threadName: String, throwable: Throwable, timestampMs: Long = System.currentTimeMillis()) {
        runCatching {
            val file = crashFileProvider()
            file.parentFile?.mkdirs()
            val sw = StringWriter()
            PrintWriter(sw).use { pw -> throwable.printStackTrace(pw) }
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val payload = buildString {
                appendLine("Time: ${fmt.format(Date(timestampMs))}")
                appendLine("Thread: $threadName")
                append(sw.toString().trimEnd())
            }
            val redacted = LogRedactor.redact(payload).take(MAX_CRASH_CHARS)
            file.writeText(redacted, Charsets.UTF_8)
        }
    }

    companion object {
        private const val DIR_NAME = "diagnostics"
        private const val FILE_NAME = "last_crash.txt"
        private const val EXIT_CLEARED_FILE_NAME = "last_exit_cleared_ms.txt"
        private const val MAX_CRASH_CHARS = 16 * 1024

        @Volatile
        private var installed = false

        fun install(context: Context) {
            if (installed) return
            synchronized(this) {
                if (installed) return
                val store = CrashLogStore(context.applicationContext ?: context)
                val previous = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    store.recordCrash(thread.name, throwable)
                    previous?.uncaughtException(thread, throwable)
                }
                installed = true
            }
        }
    }
}
