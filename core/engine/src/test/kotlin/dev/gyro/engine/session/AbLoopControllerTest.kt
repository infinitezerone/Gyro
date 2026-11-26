package dev.gyro.engine.session

import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AbLoopControllerTest {

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var store: PlaybackStore
    private lateinit var controller: AbLoopController

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        store = PlaybackStore()
        controller = AbLoopController(bridge, store)
        controller.registerObservers()
    }

    @Test
    fun registerObservers_registersAbLoopAAndBAsStrings() {
        assertTrue(bridge.observedProperties.containsKey("ab-loop-a"))
        assertEquals(MpvNativeBridge.Format.STRING, bridge.observedProperties["ab-loop-a"])
        assertTrue(bridge.observedProperties.containsKey("ab-loop-b"))
        assertEquals(MpvNativeBridge.Format.STRING, bridge.observedProperties["ab-loop-b"])
    }

    @Test
    fun initialState_hasNoLoop() {
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)
        assertEquals(-1.0, controller.abLoopBSeconds.value, 0.0001)
        assertEquals(-1.0, store.state.value.abLoopASeconds, 0.0001)
        assertEquals(-1.0, store.state.value.abLoopBSeconds, 0.0001)
    }

    @Test
    fun explicitSetLoopAAndB_updatesMpvPropertiesAndState() {
        controller.setLoopA(12.34)
        assertEquals(12.34, controller.abLoopASeconds.value, 0.0001)
        assertEquals(12.34, bridge.getPropertyDouble("ab-loop-a") ?: Double.NaN, 0.0001)

        controller.setLoopB(56.78)
        assertEquals(56.78, controller.abLoopBSeconds.value, 0.0001)
        assertEquals(56.78, bridge.getPropertyDouble("ab-loop-b") ?: Double.NaN, 0.0001)

        controller.clearLoop()
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)
        assertEquals(-1.0, controller.abLoopBSeconds.value, 0.0001)
        assertEquals("no", bridge.properties["ab-loop-a"])
        assertEquals("no", bridge.properties["ab-loop-b"])
    }

    @Test
    fun lifecycleEvents_resetLoopPoints() {
        controller.setLoopA(10.0)
        controller.setLoopB(20.0)

        controller.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.FILE_LOADED))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)
        assertEquals(-1.0, controller.abLoopBSeconds.value, 0.0001)

        controller.setLoopA(15.0)
        controller.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.END_FILE))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)

        controller.setLoopA(20.0)
        controller.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.SHUTDOWN))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)
    }

    @Test
    fun propertyParsing_handlesEdgeCases() {
        controller.onEvent(MpvEvent.StringProperty("ab-loop-a", "no"))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)

        controller.onEvent(MpvEvent.StringProperty("ab-loop-a", "NO"))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)

        controller.onEvent(MpvEvent.StringProperty("ab-loop-a", ""))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)

        controller.onEvent(MpvEvent.StringProperty("ab-loop-a", "invalid_number"))
        assertEquals(-1.0, controller.abLoopASeconds.value, 0.0001)

        controller.onEvent(MpvEvent.StringProperty("ab-loop-a", "0.0"))
        assertEquals(0.0, controller.abLoopASeconds.value, 0.0001)

        controller.onEvent(MpvEvent.StringProperty("ab-loop-a", "123.456"))
        assertEquals(123.456, controller.abLoopASeconds.value, 0.0001)
    }

    @Test
    fun overshootingBWhilePlaying_seeksBackToAWithCooldownAndIgnoresPause() {
        var fakeClockMs = 1_000L
        val timedController = AbLoopController(bridge, store, nowMs = { fakeClockMs })
        timedController.setLoopA(10.0)
        timedController.setLoopB(20.0)

        // While paused, seeking past B does not yank playback
        store.update { it.copy(isPlaying = false) }
        timedController.onEvent(MpvEvent.DoubleProperty("time-pos", 25.0))
        assertTrue(bridge.commands.isEmpty())

        // While playing, time-pos < A does not yank playback
        store.update { it.copy(isPlaying = true) }
        timedController.onEvent(MpvEvent.DoubleProperty("time-pos", 5.0))
        assertTrue(bridge.commands.isEmpty())

        // While playing, time-pos >= B seeks back to A
        timedController.onEvent(MpvEvent.DoubleProperty("time-pos", 20.1))
        assertEquals(1, bridge.commands.size)
        assertEquals(listOf("seek", "10.0", "absolute", "exact"), bridge.commands.last().toList())

        // Inside 250ms cooldown: suppressed
        fakeClockMs += 100L
        timedController.onEvent(MpvEvent.DoubleProperty("time-pos", 20.2))
        assertEquals(1, bridge.commands.size)

        // After 250ms cooldown: triggers again
        fakeClockMs += 200L
        timedController.onEvent(MpvEvent.DoubleProperty("time-pos", 22.0))
        assertEquals(2, bridge.commands.size)
        assertEquals(listOf("seek", "10.0", "absolute", "exact"), bridge.commands.last().toList())
    }

    @Test
    fun eofReachedWithActiveLoop_seeksToAAndUnpauses() {
        controller.setLoopA(12.0)
        controller.setLoopB(30.0)
        bridge.setPropertyBoolean("pause", true)

        controller.onEvent(MpvEvent.FlagProperty("eof-reached", true))

        assertEquals(listOf("seek", "12.0", "absolute", "exact"), bridge.commands.last().toList())
        assertEquals(false, bridge.getPropertyBoolean("pause"))
    }
}
