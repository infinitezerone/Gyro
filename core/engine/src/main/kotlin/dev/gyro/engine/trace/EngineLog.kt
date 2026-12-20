package dev.gyro.engine.trace

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Platform-safe logger and bounded in-memory ring buffer for `:core:engine`.
 *
 * Isolates `android.util.Log` to a single boundary and swallows stub exceptions when
 * the engine runs in pure JVM environments without an Android runtime.
 */
internal object EngineLog {
    private const val MAX_LINES = 500
    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_LINES)
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    fun d(tag: String, msg: String) {
        record("D", tag, msg, null)
        runCatching { Log.d(tag, msg) }
    }

    fun i(tag: String, msg: String) {
        record("I", tag, msg, null)
        runCatching { Log.i(tag, msg) }
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) {
        record("W", tag, msg, tr)
        runCatching {
            if (tr != null) Log.w(tag, msg, tr) else Log.w(tag, msg)
        }
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        record("E", tag, msg, tr)
        runCatching {
            if (tr != null) Log.e(tag, msg, tr) else Log.e(tag, msg)
        }
    }

    fun snapshot(): String = synchronized(lock) {
        buffer.joinToString(separator = "\n")
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
    }

    private fun record(level: String, tag: String, msg: String, tr: Throwable?) {
        val stamp = timeFormat.get()?.format(Date()) ?: ""
        val suffix = tr?.let { " | ${it::class.java.simpleName}: ${it.message.orEmpty()}" }.orEmpty()
        val line = "$stamp $level/$tag: ${msg.replace('\n', ' ')}$suffix"
        synchronized(lock) {
            if (buffer.size >= MAX_LINES) {
                buffer.removeFirst()
            }
            buffer.addLast(line)
        }
    }
}
