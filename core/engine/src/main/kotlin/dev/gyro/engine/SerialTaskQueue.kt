package dev.gyro.engine

import dev.gyro.engine.trace.EngineLog
import dev.gyro.engine.trace.MpvCallTrace
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-consumer FIFO queue used to move work off a thread that must never block.
 *
 * Two callers rely on it:
 * - mpv writes: the core lock is held by whoever is decoding, so a wedged vendor decoder blocks
 *   `mpv_set_property`/`mpv_command` forever. Any delivery thread calling them synchronously (UI
 *   thread, event pump, audio-focus callback) stops responding with it, which is what turned a
 *   broken decoder into an ANR.
 * - event handling: the mpv event pump resumes collectors inline, and those handlers read mpv
 *   (`track-list`, `video-out-params`, `hwdec-current`). A blocked read there would stop the whole
 *   pipeline, so the pump now only enqueues and this queue runs the handlers in order.
 *
 * Reads are deliberately never routed through the queue they would block: a stuck read at the head
 * would take every later task down with it.
 */
class SerialTaskQueue(
    private val threadName: String,
) {
    private val tasks = LinkedBlockingQueue<() -> Unit>()
    private val started = AtomicBoolean(false)
    private val onWorkerThread = ThreadLocal<Boolean>()

    /** True while the calling thread is the queue's consumer, so re-entrant work runs inline. */
    val isWorkerThread: Boolean
        get() = onWorkerThread.get() == true

    fun execute(task: () -> Unit) {
        ensureStarted()
        val caller = MpvCallTrace.currentThreadLabel()
        tasks.put { MpvCallTrace.withThreadLabel(caller, task) }
    }

    /** Drops everything that has not started yet; used when the owner goes away. */
    fun clear() {
        tasks.clear()
    }

    private fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        Thread({
            onWorkerThread.set(true)
            while (true) {
                val task = try {
                    tasks.take()
                } catch (_: InterruptedException) {
                    return@Thread
                }
                try {
                    task()
                } catch (t: Throwable) {
                    EngineLog.e("SerialTaskQueue", "$threadName task failed", t)
                }
            }
        }, threadName).apply { isDaemon = true }.start()
    }
}
