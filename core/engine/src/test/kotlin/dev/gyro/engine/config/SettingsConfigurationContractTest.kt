package dev.gyro.engine.config

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.core.model.HDR_OUTPUT_AUTO
import dev.gyro.core.model.HDR_OUTPUT_SDR
import dev.gyro.core.model.HWDEC_SOFTWARE
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.SCALE_LANCZOS
import dev.gyro.core.model.SUB_ASS_OVERRIDE_FORCE
import dev.gyro.core.model.SUB_ASS_OVERRIDE_RESPECT
import dev.gyro.core.model.TONE_MAPPING_BT2446A
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.audio.AudioEffectsController
import dev.gyro.engine.model.HdrDisplayCapabilities
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsConfigurationContractTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var testContext: Context

    @Before
    fun setUp() {
        val filesDir = tempFolder.newFolder("contract_test")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
    }

    private fun createEngine(bridge: FakeMpvNativeBridge): GyroPlayerEngine = GyroPlayerEngine(
        context = testContext,
        bridge = bridge,
        ioDispatcher = Dispatchers.Unconfined,
        defaultDispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun coldStart_appliesAllPlaybackRelevantUserSettings() {
        val bridge = FakeMpvNativeBridge()
        val engine = createEngine(bridge)

        val settings = UserSettings(
            defaultHwdec = HWDEC_SOFTWARE,
            hdrOutputMode = HDR_OUTPUT_SDR,
            toneMappingAlgorithm = TONE_MAPPING_BT2446A,
            videoScale = SCALE_LANCZOS,
            highQualityRendering = true,
            interpolation = true,
            audioPassthrough = true,
            preferredAudioLanguages = "zh,chi",
            subAutoLoad = false,
            preferredSubtitleLanguages = "en,eng",
            subtitleScale = 1.2,
            subtitlePositionPercent = 95L,
            subAssOverrideMode = SUB_ASS_OVERRIDE_FORCE,
            debandStrength = "medium",
            nightMode = true,
        )

        engine.configure(settings = settings)
        engine.warmUp()

        assertEquals(HWDEC_SOFTWARE, bridge.options["hwdec"])
        assertEquals("no", bridge.options["hdr-capable"])
        assertEquals(HdrOutputMode.SDR, engine.state.value.hdrOutputMode)
        assertEquals("bt.2446a", bridge.options["tone-mapping"])
        assertEquals("lanczos", bridge.options["scale"])
        assertEquals("spline36", bridge.options["cscale"])
        assertEquals("mitchell", bridge.options["dscale"])
        assertEquals("yes", bridge.options["correct-downscaling"])
        assertEquals("yes", bridge.options["linear-downscaling"])
        assertEquals("yes", bridge.options["sigmoid-upscaling"])
        assertEquals("zh,chi", bridge.options["alang"])
        assertEquals("no", bridge.options["sub-auto"])
        assertEquals("en,eng", bridge.options["slang"])
        assertEquals("1.2", bridge.options["sub-scale"])
        assertEquals("95", bridge.options["sub-pos"])
        assertEquals("force", bridge.options["sub-ass-override"])
        assertEquals("yes", bridge.options["deband"])

        // Subsystem-owned cold-start settings applied post-init
        assertEquals("display-resample", bridge.properties["video-sync"])
        assertEquals("yes", bridge.properties["interpolation"])
        assertEquals("oversample", bridge.properties["tscale"])
        assertEquals("ac3,eac3,dts-hd,truehd,dtse", bridge.properties["audio-spdif"])
        assertEquals(AudioEffectsController.FILTER_DYNAUDNORM, bridge.properties["af"])
        assertTrue(engine.audio.nightMode.value)
        assertEquals(1.2, engine.tuning.subtitleScale.value, 0.001)
        assertEquals(95L, engine.tuning.subtitlePositionPercent.value)
        assertEquals(SUB_ASS_OVERRIDE_FORCE, engine.tuning.subAssOverrideMode.value.persistedKey)
    }

    @Test
    fun runtimeUpdate_appliesAllPlaybackRelevantUserSettings() {
        val bridge = FakeMpvNativeBridge()
        val engine = createEngine(bridge)
        engine.configure(settings = UserSettings(hdrOutputMode = HDR_OUTPUT_AUTO))
        engine.warmUp()

        // Establish HDR10 active state on an HDR-capable display first
        engine.render.setDisplayCapabilities(
            HdrDisplayCapabilities(
                supportedHdrTypes = setOf(HdrDisplayCapabilities.HdrType.HDR10),
                peakLuminanceNits = 1000f
            )
        )
        bridge.emitPropertyString("video-params/gamma", "pq")
        assertEquals("pq", bridge.properties["hdr-output"])

        val updatedSettings = UserSettings(
            defaultHwdec = HWDEC_SOFTWARE,
            hdrOutputMode = HDR_OUTPUT_SDR,
            toneMappingAlgorithm = TONE_MAPPING_BT2446A,
            videoScale = SCALE_LANCZOS,
            highQualityRendering = true,
            interpolation = true,
            audioPassthrough = true,
            preferredAudioLanguages = "ja,jpn",
            subAutoLoad = false,
            preferredSubtitleLanguages = "zh,chi",
            subtitleScale = 1.5,
            subtitlePositionPercent = 90L,
            subAssOverrideMode = SUB_ASS_OVERRIDE_FORCE,
            debandStrength = "medium",
            nightMode = true,
        )

        engine.configure(settings = updatedSettings)

        assertEquals(HWDEC_SOFTWARE, bridge.properties["hwdec"])
        assertEquals("no", bridge.properties["hdr-output"])
        assertEquals("auto", bridge.properties["target-trc"])
        assertEquals("bt.709", bridge.properties["target-prim"])
        assertEquals("bt.2446a", bridge.properties["tone-mapping"])
        assertEquals("lanczos", bridge.properties["scale"])
        assertEquals("spline36", bridge.properties["cscale"])
        assertEquals("mitchell", bridge.properties["dscale"])
        assertEquals("ja,jpn", bridge.properties["alang"])
        assertEquals("no", bridge.properties["sub-auto"])
        assertEquals("zh,chi", bridge.properties["slang"])
        assertEquals("1.5", bridge.properties["sub-scale"])
        assertEquals("90", bridge.properties["sub-pos"])
        assertEquals("force", bridge.properties["sub-ass-override"])
        assertEquals(1.5, engine.tuning.subtitleScale.value, 0.001)
        assertEquals(90L, engine.tuning.subtitlePositionPercent.value)
        assertEquals(SUB_ASS_OVERRIDE_FORCE, engine.tuning.subAssOverrideMode.value.persistedKey)
        assertEquals("yes", bridge.properties["deband"])
        assertEquals("display-resample", bridge.properties["video-sync"])
        assertEquals("yes", bridge.properties["interpolation"])
        assertEquals("oversample", bridge.properties["tscale"])
        assertEquals("ac3,eac3,dts-hd,truehd,dtse", bridge.properties["audio-spdif"])
        assertEquals(AudioEffectsController.FILTER_DYNAUDNORM, bridge.properties["af"])
        assertTrue(engine.audio.nightMode.value)

        // Toggle stateful switches back off
        engine.configure(
            settings = updatedSettings.copy(
                interpolation = false,
                audioPassthrough = false,
                preferredAudioLanguages = "",
                preferredSubtitleLanguages = "",
                subtitleScale = 1.0,
                subtitlePositionPercent = 100L,
                subAssOverrideMode = SUB_ASS_OVERRIDE_RESPECT,
                debandStrength = "off",
                nightMode = false,
            )
        )

        assertEquals("audio", bridge.properties["video-sync"])
        assertEquals("no", bridge.properties["interpolation"])
        assertEquals("", bridge.properties["audio-spdif"])
        assertEquals("", bridge.properties["alang"])
        assertEquals("", bridge.properties["slang"])
        assertEquals("1.0", bridge.properties["sub-scale"])
        assertEquals("100", bridge.properties["sub-pos"])
        assertEquals("no", bridge.properties["sub-ass-override"])
        assertEquals(1.0, engine.tuning.subtitleScale.value, 0.001)
        assertEquals(100L, engine.tuning.subtitlePositionPercent.value)
        assertEquals(SUB_ASS_OVERRIDE_RESPECT, engine.tuning.subAssOverrideMode.value.persistedKey)
        assertEquals("no", bridge.properties["deband"])
        assertEquals("", bridge.properties["af"])
        assertFalse(engine.audio.nightMode.value)
    }

    @Test
    fun runtimeDiff_preservesLayer3MpvConfOverridesWhenUnrelatedSettingChanges() {
        val bridge = FakeMpvNativeBridge()
        val engine = createEngine(bridge)
        val userOptions = mapOf(
            "scale" to "ewa_lanczos",
            "video-sync" to "display-resample",
        )

        engine.configure(userOptions = userOptions, settings = UserSettings(debandStrength = "off"))
        engine.warmUp()

        assertEquals("ewa_lanczos", bridge.options["scale"])
        assertEquals("display-resample", bridge.options["video-sync"])
        bridge.properties.clear()

        // Only toggle deband at runtime; Layer 2 overrides must remain untouched
        engine.configure(userOptions = userOptions, settings = UserSettings(debandStrength = "medium"))

        assertEquals("yes", bridge.properties["deband"])
        assertFalse(bridge.properties.containsKey("scale"))
        assertFalse(bridge.properties.containsKey("video-sync"))
        assertFalse(bridge.properties.containsKey("tone-mapping"))
        assertFalse(bridge.properties.containsKey("dscale"))
    }

    @Test
    fun mpvConfWinsOverGlobalInterpolationAndAudioPassthroughUntilRemoved() {
        val bridge = FakeMpvNativeBridge()
        val engine = createEngine(bridge)
        val userOptions = mapOf(
            "interpolation" to "no",
            "audio-spdif" to "ac3",
        )

        engine.configure(
            userOptions = userOptions,
            settings = UserSettings(interpolation = true, audioPassthrough = true),
        )
        engine.warmUp()

        assertEquals("no", bridge.options["interpolation"])
        assertEquals("ac3", bridge.options["audio-spdif"])
        assertFalse(bridge.properties.containsKey("interpolation"))
        assertFalse(bridge.properties.containsKey("audio-spdif"))

        // Toggling global UI switches while mpv.conf keeps them must not overwrite mpv.conf.
        bridge.properties.clear()
        engine.configure(
            userOptions = userOptions,
            settings = UserSettings(interpolation = false, audioPassthrough = false),
        )
        assertFalse(bridge.properties.containsKey("interpolation"))
        assertFalse(bridge.properties.containsKey("audio-spdif"))

        // Removing them from mpv.conf restores control to global UI settings.
        engine.configure(
            userOptions = emptyMap(),
            settings = UserSettings(interpolation = true, audioPassthrough = true),
        )
        assertEquals("yes", bridge.properties["interpolation"])
        assertEquals("ac3,eac3,dts-hd,truehd,dtse", bridge.properties["audio-spdif"])
    }
}
