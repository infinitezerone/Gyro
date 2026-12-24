package dev.gyro.engine.trace

import android.util.Log

/**
 * Lightweight monotonic phase tracer across switch/surface/shutter boundaries.
 *
 * Besides streaming each phase to logcat, it retains a bounded in-memory timeline for the active
 * switch and emits a single compact `SUMMARY` line in [end] so per-process logcat throttling
 * (e.g. ColorOS 300 lines/s) cannot erase the critical path breakdown.
 */
object SwitchTrace {
    private const val TAG = "SWITCH_TRACE"
    private const val MAX_ENTRIES = 64

    @Volatile
    var lastSwitchStartTime: Long = 0L

    private val lock = Any()
    private val timeline = ArrayDeque<String>(MAX_ENTRIES)
    private var truncatedCount = 0

    private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

    fun start(label: String, details: String = "") {
        val now = monotonicMs()
        lastSwitchStartTime = now
        synchronized(lock) {
            timeline.clear()
            truncatedCount = 0
            timeline.addLast("$label@0")
        }
        runCatching { Log.i(TAG, "[T+0ms] ▶ $label $details") }
    }

    fun log(stage: String, details: String = "") {
        val now = monotonicMs()
        val start = lastSwitchStartTime
        val diff = if (start > 0L) now - start else 0L
        record(stage, diff)
        runCatching { Log.i(TAG, "[T+${diff}ms] ├─ $stage $details") }
    }

    fun end(stage: String, details: String = "") {
        val now = monotonicMs()
        val start = lastSwitchStartTime
        val diff = if (start > 0L) now - start else 0L
        record(stage, diff)
        val summaryLine = formatSummary(diff)
        runCatching {
            Log.i(TAG, "[T+${diff}ms] ⏹ $stage $details (Total: ${diff}ms)")
            Log.i(TAG, summaryLine)
        }
    }

    fun snapshotSummary(): String {
        val start = lastSwitchStartTime
        val diff = if (start > 0L) monotonicMs() - start else 0L
        return formatSummary(diff)
    }

    private fun record(stage: String, diffMs: Long) {
        synchronized(lock) {
            if (timeline.size < MAX_ENTRIES) {
                timeline.addLast("$stage@$diffMs")
            } else {
                truncatedCount++
            }
        }
    }

    private fun formatSummary(totalMs: Long): String = synchronized(lock) {
        buildString {
            append("SUMMARY total=").append(totalMs).append("ms | ")
            timeline.forEachIndexed { index, entry ->
                if (index > 0) append(" -> ")
                append(entry)
            }
            if (truncatedCount > 0) {
                append(" (+").append(truncatedCount).append(" dropped)")
            }
        }
    }

    internal fun resetForTest() {
        lastSwitchStartTime = 0L
        synchronized(lock) {
            timeline.clear()
            truncatedCount = 0
        }
    }
}
