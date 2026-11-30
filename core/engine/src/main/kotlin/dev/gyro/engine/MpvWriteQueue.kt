package dev.gyro.engine

import dev.gyro.engine.trace.EngineLog
import dev.gyro.engine.trace.MpvCallTrace
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single FIFO queue for every mutating Kotlin→mpv call.
 *
 * The mpv core lock is held by whoever is decoding, so a wedged vendor decoder blocks
 * `mpv_set_property`/`mpv_command` forever. Any delivery thread that calls them synchronously
 * (UI thread, event pump, audio-focus callback) stops responding with it, which is what turned a
 * broken decoder into an ANR. Handing the write to this one queue keeps the caller free, keeps the
 * original order, and bounds the damage to a single thread that is stuck inside mpv.
 *
 * Reads are deliberately not routed here: they would block the queue head and take every later
 * write down with them.
 */
internal class MpvWriteQueue(
    private val threadName: String = "MpvWrite",
) {
    private val tasks = LinkedBlockingQueue<() -> Unit>()
    private val started = AtomicBoolean(false)
    private val onWriterThread = ThreadLocal<Boolean>()

    /** True while the calling thread is the queue's consumer, so re-entrant writes run inline. */
    val isWriterThread: Boolean
        get() = onWriterThread.get() == true

    fun execute(task: () -> Unit) {
        ensureStarted()
        val caller = MpvCallTrace.currentThreadLabel()
        tasks.put { MpvCallTrace.withThreadLabel(caller, task) }
    }

    /** Drops everything that has not started yet; used when the native instance goes away. */
    fun clear() {
        tasks.clear()
    }

    private fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        Thread({
            onWriterThread.set(true)
            while (true) {
                val task = try {
                    tasks.take()
                } catch (_: InterruptedException) {
                    return@Thread
                }
                try {
                    task()
                } catch (t: Throwable) {
                    EngineLog.e("MpvWriteQueue", "mpv write failed", t)
                }
            }
        }, threadName).apply { isDaemon = true }.start()
    }
}
