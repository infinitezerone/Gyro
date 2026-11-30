package dev.gyro.engine

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvWriteQueueTest {

    @Test
    fun `runs tasks in fifo order off the caller thread`() {
        val queue = MpvWriteQueue("test-mpv-write")
        val caller = Thread.currentThread()
        val done = CountDownLatch(3)
        val order = Collections.synchronizedList(mutableListOf<Int>())

        repeat(3) { index ->
            queue.execute {
                order += index
                assertFalse("tasks must not run on the caller", Thread.currentThread() === caller)
                assertTrue(queue.isWriterThread)
                done.countDown()
            }
        }

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(0, 1, 2), order)
    }

    @Test
    fun `clear drops tasks that have not started`() {
        val queue = MpvWriteQueue("test-mpv-write-clear")
        val blocking = CountDownLatch(1)
        val blockedTaskStarted = CountDownLatch(1)
        val droppedTaskRan = CountDownLatch(1)

        queue.execute {
            blockedTaskStarted.countDown()
            blocking.await(5, TimeUnit.SECONDS)
        }
        assertTrue(blockedTaskStarted.await(5, TimeUnit.SECONDS))

        queue.execute { droppedTaskRan.countDown() }
        queue.clear()
        blocking.countDown()

        assertFalse(droppedTaskRan.await(200, TimeUnit.MILLISECONDS))
    }
}
