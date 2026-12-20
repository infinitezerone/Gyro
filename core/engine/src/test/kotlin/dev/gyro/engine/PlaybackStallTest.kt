@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackStallTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildEngine(
        bridge: FakeMpvNativeBridge,
        dispatcher: CoroutineDispatcher,
    ): GyroPlayerEngine {
        val filesDir = tempFolder.newFolder("stall_${System.nanoTime()}")
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        return GyroPlayerEngine(
            context = context,
            bridge = bridge,
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )
    }

    @Test
    fun `cache-buffering-state updates diagnostics percentage clamped and resets on FILE_LOADED`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("https://cdn.example.com/stream.mkv")
            runCurrent()

            bridge.emitPropertyLong("cache-buffering-state", 68L)
            runCurrent()
            assertEquals(68, engine.diagnostics.value.cacheBufferingPercent)

            bridge.emitPropertyLong("cache-buffering-state", 140L)
            runCurrent()
            assertEquals(100, engine.diagnostics.value.cacheBufferingPercent)

            bridge.emitFileLoaded()
            runCurrent()
            assertEquals(0, engine.diagnostics.value.cacheBufferingPercent)
        } finally {
            engine.release()
        }
    }
}
