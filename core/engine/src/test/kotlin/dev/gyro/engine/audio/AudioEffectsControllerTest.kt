package dev.gyro.engine.audio

import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudioEffectsControllerTest {

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var controller: AudioEffectsController

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        controller = AudioEffectsController(bridge)
    }

    @Test
    fun testInitialState() {
        assertEquals(100.0, controller.softwareVolume.value, 0.001)
        assertFalse(controller.nightMode.value)
        assertFalse(controller.stereoDownmix.value)
        assertEquals(null, bridge.properties["af"])
    }

    @Test
    fun testVolumeOverdrive_setsGainAndActivatesLimiter() {
        controller.setSoftwareVolume(150.0)

        assertEquals(150.0, controller.softwareVolume.value, 0.001)
        assertEquals(150.0, bridge.properties["volume"] as Double, 0.001)
        assertEquals(AudioEffectsController.FILTER_ALIMITER, bridge.properties["af"])
    }

    @Test
    fun testVolumeOverdrive_clamping() {
        controller.setSoftwareVolume(250.0)
        assertEquals(200.0, controller.softwareVolume.value, 0.001)
        assertEquals(200.0, bridge.properties["volume"] as Double, 0.001)

        controller.setSoftwareVolume(50.0)
        assertEquals(100.0, controller.softwareVolume.value, 0.001)
        assertEquals(100.0, bridge.properties["volume"] as Double, 0.001)
    }

    @Test
    fun testVolumeOverdrive_limiterRemovedAt100() {
        controller.setSoftwareVolume(175.0)
        assertEquals(AudioEffectsController.FILTER_ALIMITER, bridge.properties["af"])

        controller.setSoftwareVolume(100.0)
        assertEquals("", bridge.properties["af"])
    }

    @Test
    fun testVolumeOverdrive_resetSoftwareGainSafety() {
        controller.setSoftwareVolume(180.0)
        assertEquals(180.0, controller.softwareVolume.value, 0.001)

        controller.resetSoftwareGain()

        assertEquals(100.0, controller.softwareVolume.value, 0.001)
        assertEquals(100.0, bridge.properties["volume"] as Double, 0.001)
        assertEquals("", bridge.properties["af"])
    }

    @Test
    fun testCompositeAudioFilters_ordering() {
        // 1. Stereo downmix
        controller.setStereoDownmix(true)
        assertEquals(AudioEffectsController.FILTER_STEREO_DOWNMIX, bridge.properties["af"])

        // 2. Night mode
        controller.setNightMode(true)
        val expectedDownmixAndNight =
            "${AudioEffectsController.FILTER_STEREO_DOWNMIX},${AudioEffectsController.FILTER_DYNAUDNORM}"
        assertEquals(expectedDownmixAndNight, bridge.properties["af"])

        // 3. Limiter
        controller.setSoftwareVolume(160.0)
        val expectedAllThree =
            "${AudioEffectsController.FILTER_STEREO_DOWNMIX},${AudioEffectsController.FILTER_DYNAUDNORM},${AudioEffectsController.FILTER_ALIMITER}"
        assertEquals(expectedAllThree, bridge.properties["af"])
    }

    @Test
    fun testUserBaseAf_isPreservedWhenEffectsChange() {
        controller.userBaseAf = "lavfi=[bs2b=profile=default]"
        controller.setSoftwareVolume(150.0)

        val expected = "lavfi=[bs2b=profile=default],${AudioEffectsController.FILTER_ALIMITER}"
        assertEquals(expected, bridge.properties["af"])

        controller.setNightMode(true)
        val expectedWithNight = "lavfi=[bs2b=profile=default],${AudioEffectsController.FILTER_DYNAUDNORM},${AudioEffectsController.FILTER_ALIMITER}"
        assertEquals(expectedWithNight, bridge.properties["af"])

        controller.setSoftwareVolume(100.0)
        controller.setNightMode(false)
        assertEquals("lavfi=[bs2b=profile=default]", bridge.properties["af"])
    }

    @Test
    fun testEqualizer_appliesLavfiFilterAndLimiterWhenBoosted() {
        // 10 bands (31/62/125/.../16k): non-zero gain on bands 1 and 3.
        controller.setEqualizerGains(listOf(3.5, 0.0, -2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))

        val expected = "lavfi=[equalizer=f=31:width_type=o:width=1.0:g=3.5,equalizer=f=125:width_type=o:width=1.0:g=-2.0],${AudioEffectsController.FILTER_ALIMITER}"
        assertEquals(expected, bridge.properties["af"])
    }

    @Test
    fun testEqualizer_cutOnlyDoesNotTriggerLimiter() {
        controller.setEqualizerGains(listOf(-3.0, -1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))

        val expected = "lavfi=[equalizer=f=31:width_type=o:width=1.0:g=-3.0,equalizer=f=62:width_type=o:width=1.0:g=-1.0]"
        assertEquals(expected, bridge.properties["af"])
    }

    @Test
    fun testEqualizer_localeIndependentDecimalSeparator() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            controller.setEqualizerGains(listOf(3.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))

            val expected = "lavfi=[equalizer=f=31:width_type=o:width=1.0:g=3.5],${AudioEffectsController.FILTER_ALIMITER}"
            assertEquals(expected, bridge.properties["af"])
            assertFalse(
                "Filter string must not contain comma as decimal separator",
                (bridge.properties["af"] as String).contains("3,5")
            )
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun testAudioNormalizeDownmix_updatesPropertyAndRespectsMpvConf() {
        controller.setAudioNormalizeDownmix(true)
        assertTrue(controller.audioNormalizeDownmix.value)
        assertEquals("yes", bridge.properties["audio-normalize-downmix"])

        controller.onEngineInitialized(
            settings = UserSettings(audioNormalizeDownmix = true),
            userOptions = mapOf("audio-normalize-downmix" to "no"),
        )
        assertFalse(controller.audioNormalizeDownmix.value)

        controller.onConfigChanged(
            previousSettings = UserSettings(audioNormalizeDownmix = true),
            newSettings = UserSettings(audioNormalizeDownmix = true),
            previousUserOptions = mapOf("audio-normalize-downmix" to "no"),
            newUserOptions = emptyMap(),
        )
        assertTrue(controller.audioNormalizeDownmix.value)
        assertEquals("yes", bridge.properties["audio-normalize-downmix"])
    }

    @Test
    fun testDialogueBoost_aloneAndWithStereoDownmix() {
        controller.setDialogueBoost(true)
        assertTrue(controller.dialogueBoost.value)
        assertEquals(
            "${AudioEffectsController.FILTER_DIALOGUE_BOOST},${AudioEffectsController.FILTER_ALIMITER}",
            bridge.properties["af"],
        )

        controller.setStereoDownmix(true)
        assertEquals(
            "${AudioEffectsController.FILTER_STEREO_DOWNMIX_DIALOG_BOOST}," +
                "${AudioEffectsController.FILTER_DIALOGUE_BOOST}," +
                AudioEffectsController.FILTER_ALIMITER,
            bridge.properties["af"],
        )

        controller.setDialogueBoost(false)
        assertEquals(AudioEffectsController.FILTER_STEREO_DOWNMIX, bridge.properties["af"])
    }

    @Test
    fun testAudioChannelMode_filtersAndOrderAfterDownmix() {
        controller.setStereoDownmix(true)

        controller.setAudioChannelMode(AudioChannelMode.MONO)
        assertEquals(AudioChannelMode.MONO, controller.audioChannelMode.value)
        assertEquals(
            "${AudioEffectsController.FILTER_STEREO_DOWNMIX},${AudioEffectsController.FILTER_CHANNEL_MONO}",
            bridge.properties["af"],
        )

        controller.setAudioChannelMode(AudioChannelMode.LEFT)
        assertEquals(
            "${AudioEffectsController.FILTER_STEREO_DOWNMIX},${AudioEffectsController.FILTER_CHANNEL_LEFT}",
            bridge.properties["af"],
        )

        controller.setAudioChannelMode(AudioChannelMode.RIGHT)
        assertEquals(
            "${AudioEffectsController.FILTER_STEREO_DOWNMIX},${AudioEffectsController.FILTER_CHANNEL_RIGHT}",
            bridge.properties["af"],
        )

        controller.setAudioChannelMode(AudioChannelMode.STEREO)
        assertEquals(AudioEffectsController.FILTER_STEREO_DOWNMIX, bridge.properties["af"])
    }

    @Test
    fun testHeadphoneCrossfeed_onlyActiveInStereo() {
        controller.setHeadphoneCrossfeed(true)
        assertTrue(controller.headphoneCrossfeed.value)
        assertEquals(AudioEffectsController.FILTER_HEADPHONE_CROSSFEED, bridge.properties["af"])

        for (mode in listOf(AudioChannelMode.MONO, AudioChannelMode.LEFT, AudioChannelMode.RIGHT)) {
            controller.setAudioChannelMode(mode)
            val expectedChannel = when (mode) {
                AudioChannelMode.MONO -> AudioEffectsController.FILTER_CHANNEL_MONO
                AudioChannelMode.LEFT -> AudioEffectsController.FILTER_CHANNEL_LEFT
                AudioChannelMode.RIGHT -> AudioEffectsController.FILTER_CHANNEL_RIGHT
                AudioChannelMode.STEREO -> error("unreachable")
            }
            assertEquals(expectedChannel, bridge.properties["af"])
        }

        controller.setAudioChannelMode(AudioChannelMode.STEREO)
        assertEquals(AudioEffectsController.FILTER_HEADPHONE_CROSSFEED, bridge.properties["af"])
    }

    @Test
    fun testFullAudioFilterPipelineOrder() {
        controller.userBaseAf = "lavfi=[anull]"
        controller.setStereoDownmix(true)
        controller.setDialogueBoost(true)
        controller.setEqualizerGains(listOf(0.0, 0.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0, 0.0, 0.0))
        controller.setHeadphoneCrossfeed(true)
        controller.setNightMode(true)
        controller.setSoftwareVolume(120.0)

        val expected = listOf(
            "lavfi=[anull]",
            AudioEffectsController.FILTER_STEREO_DOWNMIX_DIALOG_BOOST,
            AudioEffectsController.FILTER_DIALOGUE_BOOST,
            "lavfi=[equalizer=f=1000:width_type=o:width=1.0:g=2.0]",
            AudioEffectsController.FILTER_HEADPHONE_CROSSFEED,
            AudioEffectsController.FILTER_DYNAUDNORM,
            AudioEffectsController.FILTER_ALIMITER,
        ).joinToString(",")
        assertEquals(expected, bridge.properties["af"])
    }

    @Test
    fun testOnEngineInitializedAndConfigChanged_syncNewAudioEnhancements() {
        val store = dev.gyro.engine.state.PlaybackStore()
        val initController = AudioEffectsController(bridge, store)
        store.update {
            it.copy(
                dialogueBoost = true,
                headphoneCrossfeed = true,
                audioChannelMode = AudioChannelMode.STEREO,
            )
        }

        initController.onEngineInitialized(
            settings = UserSettings(
                dialogueBoost = true,
                headphoneCrossfeed = true,
                audioChannelMode = AudioChannelMode.STEREO.persistedKey,
            ),
            userOptions = emptyMap(),
        )
        assertEquals(
            "${AudioEffectsController.FILTER_DIALOGUE_BOOST}," +
                "${AudioEffectsController.FILTER_HEADPHONE_CROSSFEED}," +
                AudioEffectsController.FILTER_ALIMITER,
            bridge.properties["af"],
        )

        val prev = UserSettings(
            dialogueBoost = true,
            headphoneCrossfeed = true,
            audioChannelMode = AudioChannelMode.STEREO.persistedKey,
        )
        val next = UserSettings(
            dialogueBoost = false,
            headphoneCrossfeed = false,
            audioChannelMode = AudioChannelMode.MONO.persistedKey,
        )
        initController.onConfigChanged(
            previousSettings = prev,
            newSettings = next,
            previousUserOptions = emptyMap(),
            newUserOptions = emptyMap(),
        )
        assertFalse(initController.dialogueBoost.value)
        assertFalse(initController.headphoneCrossfeed.value)
        assertEquals(AudioChannelMode.MONO, initController.audioChannelMode.value)
        assertEquals(AudioEffectsController.FILTER_CHANNEL_MONO, bridge.properties["af"])
    }

    @Test
    fun testSoftwareVolumeBaseline_fromMpvConfRestoredOnResetAndConfigChange() {
        val store = dev.gyro.engine.state.PlaybackStore()
        val scopedController = AudioEffectsController(bridge, store)

        scopedController.onEngineInitialized(
            settings = UserSettings(),
            userOptions = mapOf("volume" to "130"),
        )
        assertEquals(130.0, store.current.softwareVolumeBaseline, 0.001)
        assertEquals(130.0, scopedController.softwareVolume.value, 0.001)

        scopedController.setSoftwareVolume(180.0)
        assertEquals(180.0, scopedController.softwareVolume.value, 0.001)

        scopedController.resetSoftwareGain()
        assertEquals(130.0, scopedController.softwareVolume.value, 0.001)
        assertEquals(130.0, bridge.properties["volume"] as Double, 0.001)
        assertEquals(AudioEffectsController.FILTER_ALIMITER, bridge.properties["af"])

        scopedController.setSoftwareVolume(160.0)
        scopedController.onConfigChanged(
            previousSettings = UserSettings(),
            newSettings = UserSettings(),
            previousUserOptions = mapOf("volume" to "130"),
            newUserOptions = emptyMap(),
        )
        assertEquals(100.0, store.current.softwareVolumeBaseline, 0.001)
        assertEquals(160.0, scopedController.softwareVolume.value, 0.001)

        scopedController.reset()
        assertEquals(100.0, scopedController.softwareVolume.value, 0.001)
        assertEquals(100.0, bridge.properties["volume"] as Double, 0.001)
    }

    @Test
    fun testSoftwareVolumeBaseline_preservesSub100MpvConfVolumeOnReset() {
        val store = dev.gyro.engine.state.PlaybackStore()
        val scopedController = AudioEffectsController(bridge, store)

        scopedController.onEngineInitialized(
            settings = UserSettings(),
            userOptions = mapOf("volume" to "80"),
        )
        assertEquals(80.0, store.current.softwareVolumeBaseline, 0.001)
        assertEquals(80.0, scopedController.softwareVolume.value, 0.001)

        scopedController.setSoftwareVolume(150.0)
        assertEquals(150.0, scopedController.softwareVolume.value, 0.001)
        assertEquals(AudioEffectsController.FILTER_ALIMITER, bridge.properties["af"])

        scopedController.resetSoftwareGain()
        assertEquals(80.0, scopedController.softwareVolume.value, 0.001)
        assertEquals(80.0, bridge.properties["volume"] as Double, 0.001)
        assertEquals("", bridge.properties["af"])
    }

    @Test
    fun testVolumeObserver_syncsRuntimeChangesAndLimiterBoundary() {
        controller.registerObservers()
        assertTrue(bridge.observedProperties.containsKey("volume"))

        controller.onEvent(dev.gyro.engine.MpvEvent.DoubleProperty("volume", 140.0, bridge.currentEpoch()))
        assertEquals(140.0, controller.softwareVolume.value, 0.001)
        assertEquals(AudioEffectsController.FILTER_ALIMITER, bridge.properties["af"])

        controller.onEvent(dev.gyro.engine.MpvEvent.DoubleProperty("volume", 85.0, bridge.currentEpoch()))
        assertEquals(85.0, controller.softwareVolume.value, 0.001)
        assertEquals("", bridge.properties["af"])
    }

    @Test
    fun testRemovingVolumeFromMpvConf_resetsImmediatelyWhenUntouched() {
        val store = dev.gyro.engine.state.PlaybackStore()
        val scopedController = AudioEffectsController(bridge, store)

        scopedController.onEngineInitialized(
            settings = UserSettings(),
            userOptions = mapOf("volume" to "140"),
        )
        assertEquals(140.0, scopedController.softwareVolume.value, 0.001)

        scopedController.onConfigChanged(
            previousSettings = UserSettings(),
            newSettings = UserSettings(),
            previousUserOptions = mapOf("volume" to "140"),
            newUserOptions = emptyMap(),
        )
        assertEquals(100.0, store.current.softwareVolumeBaseline, 0.001)
        assertEquals(100.0, scopedController.softwareVolume.value, 0.001)
        assertEquals(100.0, bridge.properties["volume"] as Double, 0.001)
    }
}
