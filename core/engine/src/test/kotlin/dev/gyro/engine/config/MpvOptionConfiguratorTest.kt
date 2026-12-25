package dev.gyro.engine.config

import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvOptionConfiguratorTest {

    private val bridge = FakeMpvNativeBridge()
    private val configurator = MpvOptionConfigurator()

    @Test
    fun protectedKeysFromMpvConfAreDroppedAndInvariantsApplied() {
        configurator.apply(
            bridge,
            mapOf("vo" to "gpu", "wid" to "123", "idle" to "no", "keep-open" to "no"),
            UserSettings()
        )

        assertEquals("libmpv", bridge.options["vo"])
        assertEquals("yes", bridge.options["idle"])
        assertEquals("yes", bridge.options["keep-open"])
        assertFalse(bridge.options.containsKey("wid"))
    }

    @Test
    fun mpvConfWinsOverGuiWhenExplicit() {
        configurator.apply(
            bridge,
            mapOf("hwdec" to "no", "sub-auto" to "no"),
            UserSettings(defaultHwdec = "mediacodec-copy", subAutoLoad = true)
        )

        assertEquals("no", bridge.options["hwdec"])
        assertEquals("no", bridge.options["sub-auto"])
    }

    @Test
    fun hardwareDecodingIsTheDefault() {
        configurator.apply(bridge, emptyMap(), UserSettings(defaultHwdec = ""))

        assertEquals("mediacodec,mediacodec-copy", bridge.options["hwdec"])
        assertEquals("5", bridge.options["hwdec-software-fallback"])
        assertEquals("vo", bridge.options["framedrop"])
    }

    @Test
    fun userMpvConfKeepsTheKeysTheEngineDoesNotOwn() {
        configurator.apply(
            bridge,
            mapOf("video-sync" to "display-resample", "demuxer-max-bytes" to "8MiB"),
            UserSettings()
        )

        assertEquals("display-resample", bridge.options["video-sync"])
        assertEquals("8MiB", bridge.options["demuxer-max-bytes"])
        // Defaults still fill every key the user did not provide.
        assertEquals("${4 * 1024 * 1024}", bridge.options["demuxer-max-back-bytes"])
    }

    @Test
    fun defaultsFillTheGaps() {
        configurator.apply(bridge, emptyMap(), UserSettings())

        assertEquals("audio", bridge.options["video-sync"])
        assertEquals("", bridge.options["alang"])
        assertEquals("", bridge.options["slang"])
        assertEquals("1.0", bridge.options["sub-scale"])
        assertEquals("100", bridge.options["sub-pos"])
        assertEquals("auto", bridge.options["sub-font-provider"])
        assertEquals("no", bridge.options["sub-ass-override"])
        assertEquals("no", bridge.options["blend-subtitles"])
        assertEquals("aaudio,audiotrack,opensles", bridge.options["ao"])
        assertEquals("yes", bridge.options["audio-pitch-correction"])
        assertEquals("0.2", bridge.options["audio-buffer"])
        assertEquals("power-saving", bridge.options["aaudio-performance-mode"])
        assertEquals("scaletempo2", bridge.options["af"])
        assertEquals("200.0", bridge.options["volume-max"])
        assertEquals("no", bridge.options["hdr-compute-peak"])
        assertEquals("5", bridge.options["hwdec-software-fallback"])
        assertEquals("auto", bridge.options["dither-depth"])
        assertEquals("10", bridge.options["demuxer-readahead-secs"])
        assertEquals("${8 * 1024 * 1024}", bridge.options["demuxer-max-bytes"])
        assertEquals("${4 * 1024 * 1024}", bridge.options["demuxer-max-back-bytes"])
        assertEquals("15", bridge.options["network-timeout"])
        assertEquals("reconnect=1,reconnect_streamed=1,reconnect_delay_max=5", bridge.options["stream-lavf-o"])
        assertEquals("2", bridge.options["cache-pause-wait"])
        assertEquals("GyroPlayer/1.0 (Android; Linux)", bridge.options["user-agent"])
    }

    @Test
    fun shaderCacheDir_isAppliedWhenProvided() {
        val configWithShaders = MpvOptionConfigurator(shaderCacheDir = "/cache/mpv_shaders")
        configWithShaders.apply(bridge, emptyMap(), UserSettings())
        assertEquals("/cache/mpv_shaders", bridge.options["gpu-shader-cache-dir"])
    }

    @Test
    fun debandSubOptions_omittedWhenOffAndUseSingularThresholdWhenEnabled() {
        val configurator = MpvOptionConfigurator()
        val offBridge = FakeMpvNativeBridge()
        configurator.apply(offBridge, emptyMap(), UserSettings(debandStrength = "off"))
        assertEquals("no", offBridge.options["deband"])
        assertFalse(offBridge.options.containsKey("deband-radius"))
        assertFalse(offBridge.options.containsKey("deband-iterations"))
        assertFalse(offBridge.options.containsKey("deband-threshold"))
        assertFalse(offBridge.options.containsKey("deband-thresholds"))
        assertFalse(offBridge.options.containsKey("deband-grain"))

        val onBridge = FakeMpvNativeBridge()
        configurator.apply(onBridge, emptyMap(), UserSettings(debandStrength = "medium"))
        assertEquals("yes", onBridge.options["deband"])
        assertEquals("16", onBridge.options["deband-radius"])
        assertEquals("1", onBridge.options["deband-iterations"])
        assertEquals("48", onBridge.options["deband-threshold"])
        assertFalse(onBridge.options.containsKey("deband-thresholds"))
        assertEquals("32", onBridge.options["deband-grain"])
    }

    @Test
    fun rejectedUserOptions_areRecordedAndClearedOnValidApply() {
        val configurator = MpvOptionConfigurator()
        val rejectingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun setOptionString(name: String, value: String): Int {
                return if (name == "deband-thresholds") -4 else bridge.setOptionString(name, value)
            }
        }
        configurator.applyInitial(
            rejectingBridge,
            mapOf("deband-thresholds" to "48", "scale" to "spline36"),
            UserSettings(),
        )
        assertEquals(
            listOf(dev.gyro.core.model.MpvRejectedOption("deband-thresholds", "48", -4)),
            configurator.lastRejectedUserOptions,
        )

        configurator.applyRuntimeUpdate(
            rejectingBridge,
            UserSettings(),
            mapOf("deband-threshold" to "48", "scale" to "spline36"),
        )
        assertTrue(configurator.lastRejectedUserOptions.isEmpty())
    }

    @Test
    fun statefulConfigLifecycle_defaultsThenExplicitUpgrade() {
        val configurator = MpvOptionConfigurator()
        val bridge = FakeMpvNativeBridge()

        configurator.applyInitial(bridge, emptyMap(), UserSettings())
        org.junit.Assert.assertTrue(configurator.currentState.isDefaultsOnly)

        val upgraded = configurator.upgradeIfDefaultsOnly(
            bridge,
            mapOf("speed" to "1.5"),
            UserSettings(defaultHwdec = "mediacodec-copy")
        )
        org.junit.Assert.assertTrue(upgraded)
        assertFalse(configurator.currentState.isDefaultsOnly)
        assertEquals("mediacodec-copy", bridge.options["hwdec"])

        // Second upgrade attempt should be a no-op since it's already configured
        val secondUpgrade = configurator.upgradeIfDefaultsOnly(
            bridge,
            mapOf("speed" to "2.0"),
            UserSettings()
        )
        assertFalse(secondUpgrade)
    }

    @Test
    fun statefulConfigLifecycle_runtimeHotUpdate() {
        val configurator = MpvOptionConfigurator()
        val bridge = FakeMpvNativeBridge()

        configurator.applyRuntimeUpdate(
            bridge,
            UserSettings(defaultHwdec = "no", subAutoLoad = false),
            mapOf("panscan" to "1.0")
        )
        assertEquals("no", bridge.properties["hwdec"])
        assertEquals("no", bridge.properties["sub-auto"])
        assertEquals("1.0", bridge.properties["panscan"])
        assertFalse(configurator.currentState.isDefaultsOnly)
    }

    @Test
    fun defaultConfigPinsTheLibmpvRenderPath() {
        val configurator = MpvOptionConfigurator()
        val bridge = FakeMpvNativeBridge()

        configurator.apply(
            bridge,
            emptyMap(),
            UserSettings()
        )

        // libmpv's render API runs vo=libmpv with opengl and auto fbo format
        assertEquals("opengl", bridge.options["gpu-api"])
        assertEquals("libmpv", bridge.options["vo"])
        assertEquals("auto", bridge.options["tone-mapping"])
        assertEquals("bilinear", bridge.options["scale"])
        assertEquals("bilinear", bridge.options["cscale"])
        assertEquals("mediacodec,mediacodec-copy", bridge.options["hwdec"])
    }

    @Test
    fun highQualityModeEnablesSpline36AndAdvancedRendering() {
        val configurator = MpvOptionConfigurator()
        val bridge = FakeMpvNativeBridge()

        configurator.apply(
            bridge,
            emptyMap(),
            UserSettings(highQualityRendering = true)
        )

        assertEquals("spline36", bridge.options["scale"])
        assertEquals("spline36", bridge.options["cscale"])
        assertEquals("mitchell", bridge.options["dscale"])
        assertEquals("yes", bridge.options["correct-downscaling"])
        assertEquals("yes", bridge.options["linear-downscaling"])
        assertEquals("yes", bridge.options["sigmoid-upscaling"])
        assertEquals("auto", bridge.options["dither-depth"])
        assertFalse(bridge.options.containsKey("gamut-clipping"))
        assertEquals("auto", bridge.options["tone-mapping"])
    }

    @Test
    fun hdrCapableFollowsOutputMode() {
        val autoBridge = FakeMpvNativeBridge()
        MpvOptionConfigurator().apply(autoBridge, emptyMap(), UserSettings())
        assertEquals("yes", autoBridge.options["hdr-capable"])

        val sdrBridge = FakeMpvNativeBridge()
        MpvOptionConfigurator().apply(
            sdrBridge,
            emptyMap(),
            UserSettings(hdrOutputMode = dev.gyro.core.model.HDR_OUTPUT_SDR)
        )
        assertEquals("no", sdrBridge.options["hdr-capable"])
    }

    @Test
    fun resolveEffectiveOptions_pureFunctionVerifies3LayerPrecedence() {
        val customConfigurator = MpvOptionConfigurator(
            tlsCaFile = "/system/etc/ca.pem",
            shaderCacheDir = "/data/shaders"
        )

        val effective = customConfigurator.resolveEffectiveOptions(
            userOptions = mapOf(
                "video-sync" to "display-resample", // Layer 2 overrides Layer 1 baseline
                "scale" to "ewa_lanczos",          // Layer 2 overrides Layer 1 UI
                "hwdec" to "no",                   // Layer 2 overrides Layer 1 UI (when not wedged)
                "sub-auto" to "no",                // Layer 2 overrides Layer 1 UI
                "gpu-shader-cache-dir" to "/bad",  // dropped by Layer 3 protection
                "vo" to "gpu"                      // dropped, beaten by Layer 3
            ),
            settings = UserSettings(
                defaultHwdec = "mediacodec",
                highQualityRendering = true,
                subAutoLoad = true
            )
        )

        // Layer 1 baseline default
        assertEquals("15", effective["network-timeout"])
        // Layer 2 user mpv.conf overrides Layer 1 (baseline & UI settings)
        assertEquals("display-resample", effective["video-sync"])
        assertEquals("ewa_lanczos", effective["scale"])
        assertEquals("no", effective["hwdec"])
        assertEquals("no", effective["sub-auto"])
        // Layer 1 UI derived default untouched by user option
        assertEquals("mitchell", effective["dscale"])
        // Layer 3 Engine Invariant wins unconditionally
        assertEquals("/data/shaders", effective["gpu-shader-cache-dir"])
        assertEquals("libmpv", effective["vo"])
        assertEquals("/system/etc/ca.pem", effective["tls-ca-file"])
    }

    @Test
    fun debandConfigurationDerivesFromSettingsAndCanBeOverridden() {
        // Default is no
        configurator.apply(bridge, emptyMap(), UserSettings(debandStrength = "off"))
        assertEquals("no", bridge.options["deband"])

        // UserSettings debandStrength="medium" enables it
        configurator.apply(bridge, emptyMap(), UserSettings(debandStrength = "medium"))
        assertEquals("yes", bridge.options["deband"])

        // User explicit mpv.conf can override Layer 1
        configurator.apply(bridge, mapOf("deband" to "no"), UserSettings(debandStrength = "medium"))
        assertEquals("no", bridge.options["deband"])
    }

    @Test
    fun protectedRuntimeAndLifecycleKeysAreDroppedInInitialAndRuntimeUpdates() {
        val maliciousUserOptions = mapOf(
            "ao" to "pulse",
            "volume-max" to "500.0",
            "gpu-api" to "vulkan",
            "ytdl" to "yes",
            "fbo-format" to "rgba16f",
            "gpu-shader-cache-dir" to "/sdcard/shaders",
            "hwdec-codecs" to "h264",
            "hwdec-software-fallback" to "no",
            "framedrop" to "no"
        )

        configurator.apply(bridge, maliciousUserOptions, UserSettings())
        assertEquals("aaudio,audiotrack,opensles", bridge.options["ao"])
        assertEquals("200.0", bridge.options["volume-max"])
        assertEquals("opengl", bridge.options["gpu-api"])
        assertEquals("no", bridge.options["ytdl"])
        assertEquals("auto", bridge.options["fbo-format"])
        assertEquals("5", bridge.options["hwdec-software-fallback"])
        assertEquals("vo", bridge.options["framedrop"])

        val runtimeBridge = FakeMpvNativeBridge()
        configurator.applyRuntimeUpdate(runtimeBridge, UserSettings(), maliciousUserOptions)
        listOf("ao", "volume-max", "gpu-api", "ytdl", "fbo-format", "gpu-shader-cache-dir", "hwdec-codecs", "hwdec-software-fallback", "framedrop").forEach { key ->
            assertFalse(runtimeBridge.properties.containsKey(key))
            assertFalse(runtimeBridge.options.containsKey(key))
        }
    }

    @Test
    fun runtimeHotUpdateDoesNotResetDynamicDemuxerCache() {
        val runtimeBridge = FakeMpvNativeBridge()
        configurator.applyRuntimeUpdate(runtimeBridge, UserSettings(debandStrength = "medium"), emptyMap())

        assertEquals("yes", runtimeBridge.properties["deband"])
        assertFalse(runtimeBridge.properties.containsKey("hwdec"))
        assertFalse(runtimeBridge.properties.containsKey("scale"))
        assertFalse(runtimeBridge.properties.containsKey("cscale"))
        assertFalse(runtimeBridge.properties.containsKey("dscale"))
        assertFalse(runtimeBridge.properties.containsKey("tone-mapping"))
        assertFalse(runtimeBridge.properties.containsKey("sub-auto"))
        assertFalse(runtimeBridge.properties.containsKey("demuxer-max-bytes"))
        assertFalse(runtimeBridge.properties.containsKey("demuxer-max-back-bytes"))
        assertFalse(runtimeBridge.properties.containsKey("demuxer-readahead-secs"))
        assertFalse(runtimeBridge.options.containsKey("demuxer-max-bytes"))
        assertFalse(runtimeBridge.options.containsKey("demuxer-max-back-bytes"))
        assertFalse(runtimeBridge.options.containsKey("demuxer-readahead-secs"))
    }

    @Test
    fun runtimeHotUpdate_diffSkipsUnchangedKeysAndPreservesUserOverrides() {
        val runtimeBridge = FakeMpvNativeBridge()
        configurator.applyInitial(
            runtimeBridge,
            mapOf("scale" to "ewa_lanczos"),
            UserSettings(debandStrength = "off")
        )
        runtimeBridge.properties.clear()
        runtimeBridge.options.clear()

        // Toggle only deband while keeping user mpv.conf intact
        configurator.applyRuntimeUpdate(
            runtimeBridge,
            UserSettings(debandStrength = "medium"),
            mapOf("scale" to "ewa_lanczos")
        )

        assertEquals("yes", runtimeBridge.properties["deband"])
        assertFalse(runtimeBridge.properties.containsKey("scale"))
        assertFalse(runtimeBridge.properties.containsKey("hwdec"))
        assertFalse(runtimeBridge.properties.containsKey("sub-auto"))
        assertFalse(runtimeBridge.properties.containsKey("tone-mapping"))
    }

    @Test
    fun hdrInternalAndDownscalingHotApplyContractsAreRegistered() {
        assertTrue("hdr-output" in MpvOption.PROTECTED_KEYS)
        assertTrue("hdr-capable" in MpvOption.PROTECTED_KEYS)
        assertTrue("correct-downscaling" in MpvOption.HOT_APPLY_KEYS)
        assertTrue("linear-downscaling" in MpvOption.HOT_APPLY_KEYS)
        assertTrue("sigmoid-upscaling" in MpvOption.HOT_APPLY_KEYS)
    }

    @Test
    fun subtitleCodepageAndAppearanceOptionsDefaultAndAllowMpvConfOverride() {
        configurator.apply(bridge, emptyMap(), UserSettings())
        assertEquals("auto", bridge.options["sub-codepage"])
        assertEquals("#FFFFFFFF", bridge.options["sub-color"])
        assertEquals("2.5", bridge.options["sub-border-size"])
        assertEquals("#00000000", bridge.options["sub-back-color"])

        val customBridge = FakeMpvNativeBridge()
        configurator.apply(
            customBridge,
            mapOf("sub-codepage" to "gb18030", "sub-color" to "#FFFF0000"),
            UserSettings(
                subtitleCodepage = "utf-8",
                subtitleColor = "#FFFFFFFF",
                subtitleBorderSize = 4.0,
                subtitleBackColor = "#80000000",
            ),
        )
        assertEquals("gb18030", customBridge.options["sub-codepage"])
        assertEquals("#FFFF0000", customBridge.options["sub-color"])
        assertEquals("4.0", customBridge.options["sub-border-size"])
        assertEquals("#80000000", customBridge.options["sub-back-color"])
    }

    @Test
    fun subFont_isAppliedOnlyWhenFamilyConfigured() {
        configurator.apply(bridge, emptyMap(), UserSettings())
        assertFalse(bridge.options.containsKey("sub-font"))

        val withFont = FakeMpvNativeBridge()
        configurator.apply(withFont, emptyMap(), UserSettings(subtitleFontFamily = "Source Han Sans"))
        assertEquals("Source Han Sans", withFont.options["sub-font"])

        // 用户 mpv.conf 仍然可以覆盖 GUI 选择（Layer 3 在 Layer 2 之后）。
        val overrideBridge = FakeMpvNativeBridge()
        configurator.apply(
            overrideBridge,
            mapOf("sub-font" to "Roboto"),
            UserSettings(subtitleFontFamily = "Source Han Sans"),
        )
        assertEquals("Roboto", overrideBridge.options["sub-font"])
    }

    @Test
    fun subFontsDir_isAppliedWhenProvidedAndCanBeOverriddenByMpvConf() {
        configurator.apply(bridge, emptyMap(), UserSettings())
        assertFalse(bridge.options.containsKey("sub-fonts-dir"))

        val withFontsDir = MpvOptionConfigurator(subFontsDir = "/data/user/0/dev.gyro/files/sub_fonts")
        val fontsBridge = FakeMpvNativeBridge()
        withFontsDir.apply(fontsBridge, emptyMap(), UserSettings())
        assertEquals("/data/user/0/dev.gyro/files/sub_fonts", fontsBridge.options["sub-fonts-dir"])

        val overrideBridge = FakeMpvNativeBridge()
        withFontsDir.apply(overrideBridge, mapOf("sub-fonts-dir" to "/sdcard/Fonts"), UserSettings())
        assertEquals("/sdcard/Fonts", overrideBridge.options["sub-fonts-dir"])
    }

    @Test
    fun gamutMappingAndInverseToneMapping_applyAndHotUpdateCorrectly() {
        configurator.applyInitial(
            bridge,
            emptyMap(),
            UserSettings(gamutMappingMode = "perceptual", inverseToneMapping = true),
        )
        assertEquals("perceptual", bridge.options["gamut-mapping-mode"])
        assertEquals("yes", bridge.options["inverse-tone-mapping"])

        bridge.properties.clear()
        configurator.applyRuntimeUpdate(
            bridge,
            UserSettings(gamutMappingMode = "relative", inverseToneMapping = false),
            emptyMap(),
        )
        assertEquals("relative", bridge.properties["gamut-mapping-mode"])
        assertEquals("no", bridge.properties["inverse-tone-mapping"])
    }

    @Test
    fun audioNormalizeDownmix_appliesHotUpdatesAndRespectsMpvConfOverride() {
        configurator.applyInitial(
            bridge,
            emptyMap(),
            UserSettings(audioNormalizeDownmix = true),
        )
        assertEquals("yes", bridge.options["audio-normalize-downmix"])

        bridge.properties.clear()
        configurator.applyRuntimeUpdate(
            bridge,
            UserSettings(audioNormalizeDownmix = false),
            emptyMap(),
        )
        assertEquals("no", bridge.properties["audio-normalize-downmix"])

        val overridden = configurator.resolveEffectiveOptions(
            userOptions = mapOf("audio-normalize-downmix" to "yes"),
            settings = UserSettings(audioNormalizeDownmix = false),
        )
        assertEquals("yes", overridden["audio-normalize-downmix"])
    }

    @Test
    fun subFont_clearsRuntimePropertyUsingDeclarativeResetValue() {
        assertEquals("", MpvOption.SUB_FONT.resetValue)
        configurator.applyInitial(
            bridge,
            emptyMap(),
            UserSettings(subtitleFontFamily = "Source Han Sans"),
        )
        assertEquals("Source Han Sans", bridge.options["sub-font"])

        bridge.properties.clear()
        bridge.options.clear()
        configurator.applyRuntimeUpdate(
            bridge,
            UserSettings(subtitleFontFamily = ""),
            emptyMap(),
        )
        assertEquals("", bridge.options["sub-font"])
        assertEquals("", bridge.properties["sub-font"])
    }
}
