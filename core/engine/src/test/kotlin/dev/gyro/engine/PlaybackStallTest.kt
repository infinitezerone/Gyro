package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.session.MediaLoadCoordinator
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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
            mainDispatcher = dispatcher,
        )
    }

    @Test
    fun `a load with no progress ends as a terminal stall error`() = runTest {
        val engine = buildEngine(FakeMpvNativeBridge(), StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/stalled.mp4")

            assertTrue(engine.state.value.session is SessionPhase.Submitting)
            assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)

            advanceTimeBy(MediaLoadCoordinator.STALL_TIMEOUT_MS + 1)
            runCurrent()

            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            assertTrue(
                "expected PlaybackStalled, got ${engine.state.value.error}",
                engine.state.value.error is PlaybackError.PlaybackStalled,
            )
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a loaded file is not reported as stalled`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/loaded.mp4")
            bridge.emitFileLoaded()

            advanceTimeBy(MediaLoadCoordinator.STALL_TIMEOUT_MS + 1)
            runCurrent()

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }
}
