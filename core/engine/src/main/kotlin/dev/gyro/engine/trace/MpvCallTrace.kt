package dev.gyro.engine.trace

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Opt-in trace for Kotlin→libmpv calls.
 *
 * In debuggable apps (or with `setprop log.tag.MpvTrace DEBUG`), anomaly warnings are always
 * enabled: slow reads (`>= slowReadMs`), slow writes/commands (`>= slowWriteMs`), and UI-thread
 * blocking reads. Fast routine writes/commands (`setOption`, `observe`, `setProperty`, `command`)
 * are suppressed unless `setprop log.tag.MpvTrace VERBOSE` is set so engine initialization does
 * not exhaust per-process logcat rate limits (e.g. ColorOS 300 lines/s).
 * Calls that never return emit nothing — an in-flight watchdog is a separate layer.
 */
internal object MpvCallTrace {

    const val TAG = "MpvTrace"

    @Volatile
    internal var enabled: Boolean = defaultEnabled()

    @Volatile
    internal var verboseWrites: Boolean = defaultVerboseWrites()

    @Volatile
    internal var slowReadMs: Long = 50L

    @Volatile
    internal var slowWriteMs: Long = 50L

    @Volatile
    internal var epochProvider: () -> Long = { 0L }

    private const val RATE_LIMIT_MS = 100L
    private const val MAX_TEXT = 160
    private const val MAX_RATE_KEYS = 256

    private val lastLoggedAt = ConcurrentHashMap<String, Long>()

    private fun defaultEnabled(): Boolean =
        runCatching { Log.isLoggable(TAG, Log.DEBUG) }.getOrDefault(false)

    private fun defaultVerboseWrites(): Boolean =
        runCatching { Log.isLoggable(TAG, Log.VERBOSE) }.getOrDefault(false)

    internal fun enableIfDebuggable(context: Context) {
        if (enabled) return
        val debuggable = runCatching {
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        }.getOrDefault(false)
        if (debuggable) enabled = true
    }

    internal inline fun <T> write(op: String, key: String?, value: String?, block: () -> T): T {
        if (!enabled) return block()
        val start = System.nanoTime()
        return try {
            block()
        } finally {
            emitWrite(op, key, value, elapsedMs(start))
        }
    }

    internal inline fun <T> write(op: String, key: String?, value: Long, block: () -> T): T {
        if (!enabled) return block()
        val start = System.nanoTime()
        return try {
            block()
        } finally {
            emitWrite(op, key, value.toString(), elapsedMs(start))
        }
    }

    internal inline fun <T> write(op: String, key: String?, value: Double, block: () -> T): T {
        if (!enabled) return block()
        val start = System.nanoTime()
        return try {
            block()
        } finally {
            emitWrite(op, key, value.toString(), elapsedMs(start))
        }
    }

    internal inline fun <T> write(op: String, key: String?, value: Boolean, block: () -> T): T {
        if (!enabled) return block()
        val start = System.nanoTime()
        return try {
            block()
        } finally {
            emitWrite(op, key, value.toString(), elapsedMs(start))
        }
    }

    internal inline fun <T> write(op: String, key: String?, value: Int, block: () -> T): T {
        if (!enabled) return block()
        val start = System.nanoTime()
        return try {
            block()
        } finally {
            emitWrite(op, key, value.toString(), elapsedMs(start))
        }
    }

    internal inline fun <T> read(key: String, block: () -> T): T {
        if (!enabled) return block()
        warnBlockingReadOnUiThread(key)
        val start = System.nanoTime()
        return try {
            block()
        } finally {
            val ms = elapsedMs(start)
            if (ms >= slowReadMs) emitSlowRead(key, ms)
        }
    }

    /**
     * Reads cannot be queued (a blocked read would stall every later write), so they stay synchronous
     * on the caller. On the UI thread that is a latent ANR; flag it instead of waiting for a report.
     */
    internal fun warnBlockingReadOnUiThread(key: String) {
        if (!isOnUiThread()) return
        if (!allow("blocking-read:$key")) return
        Log.w(TAG, "BLOCKING_READ_ON_UI $key t=${threadLabel()}")
    }

    internal fun isOnUiThread(): Boolean = runCatching {
        val main = android.os.Looper.getMainLooper() ?: return@runCatching false
        android.os.Looper.myLooper() === main
    }.getOrDefault(false)

    internal inline fun command(args: Array<out String>, block: () -> Unit) {
        if (!enabled) return block()
        val start = System.nanoTime()
        try {
            block()
        } finally {
            emitCommand(args, elapsedMs(start))
        }
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000L

    internal fun shouldEmitWrite(ms: Long): Boolean =
        ms >= slowWriteMs || verboseWrites

    internal fun emitWrite(op: String, key: String?, value: String?, ms: Long) {
        if (ms >= slowWriteMs) {
            Log.w(TAG, buildWriteLine("SLOW $op", key, value, ms))
            return
        }
        if (!verboseWrites) return
        if (!allow("$op:${key.orEmpty()}")) return
        Log.d(TAG, buildWriteLine(op, key, value, ms))
    }

    internal fun emitSlowRead(key: String, ms: Long) {
        if (!allow("get:$key")) return
        Log.w(TAG, "SLOW_GET $key t=${threadLabel()} e=${epoch()} ${ms}ms")
    }

    internal fun emitCommand(args: Array<out String>, ms: Long) {
        val slow = ms >= slowWriteMs
        if (!slow && !verboseWrites) return
        if (!slow && !allow("command:${args.firstOrNull().orEmpty()}")) return
        val rendered = args.joinToString(" ") { sanitizeArg(it) }
        val line = "${if (slow) "SLOW_CMD" else "CMD"} [$rendered] t=${threadLabel()} e=${epoch()} ${ms}ms"
        if (slow) Log.w(TAG, line) else Log.d(TAG, line)
    }

    private fun buildWriteLine(op: String, key: String?, value: String?, ms: Long): String = buildString {
        append(op)
        if (key != null) append(' ').append(key)
        if (value != null) append('=').append(sanitizeValue(key, value))
        append(" t=").append(threadLabel())
        append(" e=").append(epoch())
        append(' ').append(ms).append("ms")
    }

    private val labelOverride = ThreadLocal<String?>()

    /**
     * Label of the thread that issued the call. Writes may run on the queue consumer instead of
     * the caller, so [withThreadLabel] carries the real origin across that hop.
     */
    internal fun currentThreadLabel(): String {
        labelOverride.get()?.let { return it }
        val thread = Thread.currentThread()
        val tid = runCatching { android.os.Process.myTid() }.getOrDefault(thread.id.toInt())
        return "${thread.name}#$tid"
    }

    internal fun <T> withThreadLabel(label: String, block: () -> T): T {
        val previous = labelOverride.get()
        labelOverride.set(label)
        return try {
            block()
        } finally {
            if (previous == null) labelOverride.remove() else labelOverride.set(previous)
        }
    }

    private fun threadLabel(): String = currentThreadLabel()

    private fun epoch(): Long = runCatching { epochProvider() }.getOrDefault(0L)

    private fun allow(id: String): Boolean {
        val now = System.nanoTime() / 1_000_000L
        val previous = lastLoggedAt[id]
        if (previous != null && now - previous < RATE_LIMIT_MS) return false
        if (lastLoggedAt.size > MAX_RATE_KEYS) lastLoggedAt.clear()
        lastLoggedAt[id] = now
        return true
    }

    private val SENSITIVE_KEY = Regex(
        "(?i).*(\\bheader\\b|\\bcookie\\b|\\bauthorization\\b|\\bauthenticate\\b|\\btoken\\b|\\bsecret\\b|\\bpassword\\b|\\breferrer\\b).*"
    )
    private val SENSITIVE_ARG = Regex(
        "(?i)^[^\\s=]*(header|cookie|authorization|authenticate|token|secret|password|referrer)[^=]*=.*"
    )
    private val SENSITIVE_HEADER_LINE = Regex("(?i)^(authorization|cookie|set-cookie)\\s*:.*")

    internal fun sanitizeValue(key: String?, value: String): String {
        if (key != null && SENSITIVE_KEY.matches(key)) return "<redacted>"
        return cap(if ("://" in value) sanitizeUrl(value) else value)
    }

    internal fun sanitizeArg(arg: String): String {
        if (SENSITIVE_ARG.matches(arg)) {
            return arg.substringBefore('=') + "=<redacted>"
        }
        if (SENSITIVE_HEADER_LINE.matches(arg)) {
            return arg.substringBefore(':') + ":<redacted>"
        }
        return cap(if ("://" in arg) sanitizeUrl(arg) else arg)
    }

    private fun sanitizeUrl(url: String): String {
        val scheme = url.substringBefore("://", "")
        if (scheme.isEmpty()) return cap(url)
        val rest = url.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val path = rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@')
        return cap("$scheme://$host" + if (path.isEmpty()) "" else "/$path")
    }

    private fun cap(text: String): String =
        if (text.length <= MAX_TEXT) text else text.take(MAX_TEXT) + "…"
}
