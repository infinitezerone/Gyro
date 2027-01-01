package dev.gyro.engine.config

import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.model.ResizeMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Runtime contract tests verifying that FILE-scoped settings reset on every load/switch while
 * SESSION-scoped settings survive switches and restore to their effective baselines on stop().
 */
class EngineScopeLifecycleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resetOnNextFile_containsAllNativeFileScopedProperties() {
        val options = MpvOptionConfigurator().resolveEffectiveOptions(
            userOptions = emptyMap(),
            settings = UserSettings(),
        )
        val keys = options[MpvOption.RESET_ON_NEXT_FILE.key]
            .orEmpty()
            .split(',')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()

        assertTrue(
            "Expected all native file-scoped properties in reset-on-next-file, got $keys",
            keys.containsAll(
                setOf(
                    "sub-delay",
                    "secondary-sub-delay",
                    "audio-delay",
                    "ab-loop-a",
                    "ab-loop-b",
                    "secondary-sid",
                ),
            ),
        )
    }

    @Test
    fun fileSwitch_resetsFileScopedItemsAndPreservesSessionScopedItems_stopResetsSessionToBaselines() {
        val bridge = FakeMpvNativeBridge()
        val engine = GyroPlayerEngine(bridge = bridge)
        val shaderFile = tempFolder.newFile("test.glsl").apply { writeText("// shader") }

        engine.configure(
            userOptions = mapOf(
                "brightness" to "10",
                "contrast" to "-5",
                "saturation" to "8",
                "speed" to "0.75",
                "volume" to "120",
                "sub-delay" to "0.3",
                "secondary-sub-delay" to "-0.2",
                "audio-delay" to "0.1",
            ),
            settings = UserSettings(),
        )
        engine.attachSurface(Any())
        engine.load("file:///ep1.mkv")

        // Mutate FILE-scoped controls
        engine.audio.setSoftwareVolume(175.0)
        engine.tuning.setSubtitleDelay(1.5)
        engine.tuning.setSecondarySubDelay(-0.75)
        engine.tuning.setAudioDelay(0.5)

        // Mutate SESSION-scoped controls
        engine.setResizeMode(ResizeMode.CROP)
        engine.geometry.setVideoHFlip(true)
        engine.video.setBrightness(40)
        engine.video.setContrast(25)
        engine.video.setSaturation(-20)
        engine.shaders.setShaders(listOf(shaderFile.absolutePath))
        engine.setSpeed(1.5f)
        bridge.emitPropertyDouble("speed", 1.5)

        // Manual episode switch triggers load() -> beginLoad()
        engine.load("file:///ep2.mkv")

        // FILE-scoped controls reset to their baselines
        assertEquals(120.0, engine.audio.softwareVolume.value, 0.001)
        assertEquals(0.3, engine.tuning.subtitleDelaySec.value, 0.001)
        assertEquals(-0.2, engine.tuning.secondarySubDelaySec.value, 0.001)
        assertEquals(0.1, engine.tuning.audioDelaySec.value, 0.001)

        // SESSION-scoped controls persist across episode switch
        assertEquals(ResizeMode.CROP, engine.geometry.resizeMode.value)
        assertTrue(engine.geometry.videoHFlip.value)
        assertEquals(40, engine.video.brightness.value)
        assertEquals(25, engine.video.contrast.value)
        assertEquals(-20, engine.video.saturation.value)
        assertEquals(listOf(shaderFile.absolutePath), engine.shaders.shaderState.value.activePaths)
        assertEquals(1.5f, engine.speed.value, 0.001f)

        // Session exit (stop) restores every SESSION-scoped control to its effective baseline
        engine.stop()

        assertEquals(ResizeMode.FIT, engine.geometry.resizeMode.value)
        assertFalse(engine.geometry.videoHFlip.value)
        assertEquals(10, engine.video.brightness.value)
        assertEquals(-5, engine.video.contrast.value)
        assertEquals(8, engine.video.saturation.value)
        assertFalse(engine.shaders.shaderState.value.isActive)
        assertEquals(0.75f, engine.speed.value, 0.001f)
    }

    @Test
    fun recoveryReload_preservesFileScopedVolumeAndDelays() {
        val bridge = FakeMpvNativeBridge()
        val engine = GyroPlayerEngine(bridge = bridge)
        engine.attachSurface(Any())
        engine.load("file:///stream.mkv")

        engine.audio.setSoftwareVolume(160.0)
        engine.tuning.setSubtitleDelay(0.8)
        engine.tuning.setSecondarySubDelay(-0.4)
        engine.tuning.setAudioDelay(0.2)

        engine.load(
            dev.gyro.engine.api.media.MediaItem(
                target = "file:///stream.mkv",
                startPositionMs = 12_000L,
                isRecoveryReload = true,
            ),
        )

        assertEquals(160.0, engine.audio.softwareVolume.value, 0.001)
        assertEquals(0.8, engine.tuning.subtitleDelaySec.value, 0.001)
        assertEquals(-0.4, engine.tuning.secondarySubDelaySec.value, 0.001)
        assertEquals(0.2, engine.tuning.audioDelaySec.value, 0.001)

        // Real libmpv applies reset-on-next-file on every loadfile, so the command itself must carry
        // the active delays as per-file options to survive recovery reload on device.
        val recoveryLoadCmd = bridge.commands.last { it.firstOrNull() == "loadfile" }
        val recoveryOpts = recoveryLoadCmd.getOrNull(4).orEmpty()
        assertTrue("Expected sub-delay in loadfile options: $recoveryOpts", "sub-delay=0.800" in recoveryOpts)
        assertTrue(
            "Expected secondary-sub-delay in loadfile options: $recoveryOpts",
            "secondary-sub-delay=-0.400" in recoveryOpts,
        )
        assertTrue("Expected audio-delay in loadfile options: $recoveryOpts", "audio-delay=0.200" in recoveryOpts)

        // A normal load (switching episodes) still resets all FILE-scoped controls and omits recovery delays.
        engine.load("file:///next.mkv")
        assertEquals(100.0, engine.audio.softwareVolume.value, 0.001)
        assertEquals(0.0, engine.tuning.subtitleDelaySec.value, 0.001)
        assertEquals(0.0, engine.tuning.secondarySubDelaySec.value, 0.001)
        assertEquals(0.0, engine.tuning.audioDelaySec.value, 0.001)
        val normalLoadCmd = bridge.commands.last { it.firstOrNull() == "loadfile" }
        val normalOpts = normalLoadCmd.getOrNull(4).orEmpty()
        assertFalse("Unexpected sub-delay on normal load: $normalOpts", "sub-delay=" in normalOpts)
        assertFalse(
            "Unexpected secondary-sub-delay on normal load: $normalOpts",
            "secondary-sub-delay=" in normalOpts,
        )
        assertFalse("Unexpected audio-delay on normal load: $normalOpts", "audio-delay=" in normalOpts)
    }
}
