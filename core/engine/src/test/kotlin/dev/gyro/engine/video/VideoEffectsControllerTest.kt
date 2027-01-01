package dev.gyro.engine.video

import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VideoEffectsControllerTest {

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var controller: VideoEffectsController

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        controller = VideoEffectsController(bridge)
    }

    @Test
    fun testInitialState() {
        assertFalse(controller.deband.value)
        assertEquals(0, controller.brightness.value)
        assertEquals(0, controller.contrast.value)
        assertEquals(0, controller.saturation.value)
    }

    @Test
    fun testDebandToggle() {
        controller.setDeband(true)
        assertTrue(controller.deband.value)
        assertEquals(true, bridge.properties["deband"])

        controller.setDeband(false)
        assertFalse(controller.deband.value)
        assertEquals(false, bridge.properties["deband"])
    }

    @Test
    fun testSetDebandStrength_skipsSubOptionsWhenOffAndUsesSingularThreshold() {
        controller.setDebandStrength(dev.gyro.core.model.DebandStrength.OFF)
        assertEquals(false, bridge.properties["deband"])
        assertFalse(bridge.properties.containsKey("deband-range"))
        assertFalse(bridge.properties.containsKey("deband-threshold"))
        assertFalse(bridge.properties.containsKey("deband-thresholds"))

        controller.setDebandStrength(dev.gyro.core.model.DebandStrength.HIGH)
        assertEquals(true, bridge.properties["deband"])
        assertEquals(12.0, bridge.properties["deband-range"])
        assertEquals(2.0, bridge.properties["deband-iterations"])
        assertEquals(64.0, bridge.properties["deband-threshold"])
        assertFalse(bridge.properties.containsKey("deband-thresholds"))
        assertEquals(48.0, bridge.properties["deband-grain"])
    }

    @Test
    fun testColorAdjustments_clampingAndReset() {
        controller.setBrightness(25)
        assertEquals(25, controller.brightness.value)
        assertEquals(25L, bridge.properties["brightness"])

        controller.setContrast(120) // Clamps to 100
        assertEquals(100, controller.contrast.value)
        assertEquals(100L, bridge.properties["contrast"])

        controller.setSaturation(-150) // Clamps to -100
        assertEquals(-100, controller.saturation.value)
        assertEquals(-100L, bridge.properties["saturation"])

        controller.resetColors()
        assertEquals(0, controller.brightness.value)
        assertEquals(0, controller.contrast.value)
        assertEquals(0, controller.saturation.value)
        assertEquals(0L, bridge.properties["brightness"])
        assertEquals(0L, bridge.properties["contrast"])
        assertEquals(0L, bridge.properties["saturation"])
    }

    @Test
    fun testPropertyObserverUpdates() {
        controller.onColorPropertyChanged("brightness", 15)
        assertEquals(15, controller.brightness.value)

        controller.onColorPropertyChanged("contrast", -30)
        assertEquals(-30, controller.contrast.value)

        controller.onColorPropertyChanged("saturation", 45)
        assertEquals(45, controller.saturation.value)

        controller.onDebandPropertyChanged(true)
        assertTrue(controller.deband.value)
    }

    @Test
    fun testColorBaselines_fromMpvConfRestoredOnResetAndConfigChange() {
        val store = dev.gyro.engine.state.PlaybackStore()
        val scopedController = VideoEffectsController(bridge, store)

        scopedController.onEngineInitialized(
            settings = dev.gyro.core.model.UserSettings(),
            userOptions = mapOf(
                "brightness" to "12",
                "contrast" to "-8.4",
                "saturation" to "150", // clamps to 100
            ),
        )
        assertEquals(12, store.current.brightnessBaseline)
        assertEquals(-8, store.current.contrastBaseline)
        assertEquals(100, store.current.saturationBaseline)
        assertEquals(12, scopedController.brightness.value)
        assertEquals(-8, scopedController.contrast.value)
        assertEquals(100, scopedController.saturation.value)
        assertFalse(store.current.hasColorModifications)

        // User modifies colors during session
        scopedController.setBrightness(30)
        scopedController.setContrast(5)
        scopedController.setSaturation(20)
        assertTrue(store.current.hasColorModifications)

        // Session reset restores mpv.conf baselines instead of hardcoded 0
        scopedController.reset()
        assertEquals(12, scopedController.brightness.value)
        assertEquals(-8, scopedController.contrast.value)
        assertEquals(100, scopedController.saturation.value)
        assertEquals(12L, bridge.properties["brightness"])
        assertEquals(-8L, bridge.properties["contrast"])
        assertEquals(100L, bridge.properties["saturation"])
        assertFalse(store.current.hasColorModifications)

        // Removing mpv.conf overrides resets baseline back to 0 without overwriting active values mid-session
        scopedController.setBrightness(25)
        scopedController.onConfigChanged(
            previousSettings = dev.gyro.core.model.UserSettings(),
            newSettings = dev.gyro.core.model.UserSettings(),
            previousUserOptions = mapOf("brightness" to "12"),
            newUserOptions = emptyMap(),
        )
        assertEquals(0, store.current.brightnessBaseline)
        assertEquals(25, scopedController.brightness.value)
        scopedController.resetColors()
        assertEquals(0, scopedController.brightness.value)
        assertEquals(0L, bridge.properties["brightness"])

        // Removing a baseline key while current value still equals the old baseline resets immediately.
        scopedController.onEngineInitialized(
            settings = dev.gyro.core.model.UserSettings(),
            userOptions = mapOf("contrast" to "18"),
        )
        assertEquals(18, scopedController.contrast.value)
        scopedController.onConfigChanged(
            previousSettings = dev.gyro.core.model.UserSettings(),
            newSettings = dev.gyro.core.model.UserSettings(),
            previousUserOptions = mapOf("contrast" to "18"),
            newUserOptions = emptyMap(),
        )
        assertEquals(0, store.current.contrastBaseline)
        assertEquals(0, scopedController.contrast.value)
        assertEquals(0L, bridge.properties["contrast"])
    }
}
