package dev.gyro.engine.tuning

import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.MpvNativeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTuningControllerTest {

    private val bridge = FakeMpvNativeBridge()
    private val controller = SyncTuningController(bridge)
    private var scope: CoroutineScope? = null

    @After
    fun tearDown() {
        scope?.cancel()
    }

    private fun subscribe(): Job {
        val eventScope = CoroutineScope(Job() + Dispatchers.Unconfined)
        scope = eventScope
        return controller.observeEvents(eventScope)
    }

    @Test
    fun setSubtitleDelay_roundsToTenthsAndWritesProperty() {
        controller.setSubtitleDelay(1.25)
        assertEquals(1.3, controller.subtitleDelaySec.value, 0.0)
        assertEquals(1.3, bridge.properties["sub-delay"] as Double, 0.0)
    }

    @Test
    fun setSubtitleDelay_clampsToMpvRange() {
        controller.setSubtitleDelay(42.0)
        assertEquals(10.0, controller.subtitleDelaySec.value, 0.0)
        assertEquals(10.0, bridge.properties["sub-delay"] as Double, 0.0)

        controller.setSubtitleDelay(-42.0)
        assertEquals(-10.0, controller.subtitleDelaySec.value, 0.0)
        assertEquals(-10.0, bridge.properties["sub-delay"] as Double, 0.0)
    }

    @Test
    fun setAudioDelay_clampsToFiveSeconds() {
        controller.setAudioDelay(-8.0)
        assertEquals(-5.0, controller.audioDelaySec.value, 0.0)
        assertEquals(-5.0, bridge.properties["audio-delay"] as Double, 0.0)
    }

    @Test
    fun setSubtitleScale_clampsBetweenHalfAndTriple() {
        controller.setSubtitleScale(9.0)
        assertEquals(3.0, controller.subtitleScale.value, 0.0)
        assertEquals(3.0, bridge.properties["sub-scale"] as Double, 0.0)

        controller.setSubtitleScale(0.1)
        assertEquals(0.5, controller.subtitleScale.value, 0.0)
    }

    @Test
    fun setSubtitlePosition_clampsToPercentRange() {
        controller.setSubtitlePosition(180L)
        assertEquals(100L, controller.subtitlePositionPercent.value)
        assertEquals(100L, bridge.properties["sub-pos"] as Long)

        controller.setSubtitlePosition(-20L)
        assertEquals(0L, controller.subtitlePositionPercent.value)
    }

    @Test
    fun observedProperties_fromMpvConfReachStateWithoutASetter() {
        subscribe()

        bridge.emitPropertyDouble("sub-delay", -2.5)
        bridge.emitPropertyDouble("audio-delay", 0.4)
        bridge.emitPropertyDouble("sub-scale", 1.4)
        bridge.emitPropertyLong("sub-pos", 88L)

        assertEquals(-2.5, controller.subtitleDelaySec.value, 0.0)
        assertEquals(0.4, controller.audioDelaySec.value, 0.0)
        assertEquals(1.4, controller.subtitleScale.value, 0.0)
        assertEquals(88L, controller.subtitlePositionPercent.value)
    }

    @Test
    fun resetDelays_zerosSubtitleAndAudioDelayWhilePreservingScaleAndPosition() {
        controller.setSubtitleDelay(2.4)
        controller.setAudioDelay(-1.2)
        controller.setSubtitleScale(1.5)
        controller.setSubtitlePosition(85L)

        controller.resetDelays()

        assertEquals(0.0, controller.subtitleDelaySec.value, 0.0)
        assertEquals(0.0, controller.audioDelaySec.value, 0.0)
        assertEquals(0.0, bridge.properties["sub-delay"] as Double, 0.0)
        assertEquals(0.0, bridge.properties["audio-delay"] as Double, 0.0)
        assertEquals(1.5, controller.subtitleScale.value, 0.0)
        assertEquals(85L, controller.subtitlePositionPercent.value)
    }

    @Test
    fun setSubtitleCodepage_setsPropertyAndIssuesSubReload() {
        controller.setSubtitleCodepage("  gb18030 ")
        assertEquals("gb18030", controller.subtitleCodepage.value)
        assertEquals("gb18030", bridge.properties["sub-codepage"])
        assertEquals(listOf("sub-reload"), bridge.commands.last().toList())
    }

    @Test
    fun setSubtitleFont_trimsFamilyBlankFallsBackToDefaultAndReloads() {
        controller.setSubtitleFont("  Georgia  ")
        assertEquals("Georgia", bridge.properties["sub-font"])
        assertEquals(listOf("sub-reload"), bridge.commands.last().toList())

        controller.setSubtitleFont("   ")
        assertEquals("sans-serif", bridge.properties["sub-font"])
    }

    @Test
    fun subtitleAppearanceSetters_clampBorderAndRespectMpvConfPrecedence() {
        controller.setSubtitleColor("#FFFFE066")
        controller.setSubtitleBorderSize(9.5)
        controller.setSubtitleBackColor("#80000000")

        assertEquals("#FFFFE066", controller.subtitleColor.value)
        assertEquals("#FFFFE066", bridge.properties["sub-color"])
        assertEquals(6.0, controller.subtitleBorderSize.value, 0.0)
        assertEquals(6.0, bridge.properties["sub-border-size"] as Double, 0.0)
        assertEquals("#80000000", controller.subtitleBackColor.value)
        assertEquals("#80000000", bridge.properties["sub-back-color"])

        controller.onEngineInitialized(
            UserSettings(
                subtitleCodepage = "utf-8",
                subtitleColor = "#FFFFFFFF",
                subtitleBorderSize = 2.5,
                subtitleBackColor = "#00000000",
            ),
            mapOf(
                "sub-codepage" to "shift-jis",
                "sub-color" to "#FF8CE0FF",
                "sub-border-size" to "4.0",
                "sub-back-color" to "#CC000000",
            ),
        )
        assertEquals("shift-jis", controller.subtitleCodepage.value)
        assertEquals("#FF8CE0FF", controller.subtitleColor.value)
        assertEquals(4.0, controller.subtitleBorderSize.value, 0.0)
        assertEquals("#CC000000", controller.subtitleBackColor.value)
    }

    @Test
    fun setSubAssOverride_writesPersistedKeyForEachMode() {
        controller.setSubAssOverride(SubAssOverrideMode.SCALE_ONLY)
        assertEquals(SubAssOverrideMode.SCALE_ONLY, controller.subAssOverrideMode.value)
        assertEquals("scale", bridge.properties["sub-ass-override"])

        controller.setSubAssOverride(SubAssOverrideMode.FORCE)
        assertEquals("force", bridge.properties["sub-ass-override"])

        controller.setSubAssOverride(SubAssOverrideMode.RESPECT)
        assertEquals("no", bridge.properties["sub-ass-override"])
    }

    @Test
    fun onEngineInitialized_settingsAndMpvConfResolveToMode() {
        controller.onEngineInitialized(UserSettings(subAssOverrideMode = "force"), emptyMap())
        assertEquals(SubAssOverrideMode.FORCE, controller.subAssOverrideMode.value)

        // Explicit values from mpv.conf / the config editor win over settings and map to the three tiers semantically.
        controller.onEngineInitialized(
            UserSettings(subAssOverrideMode = "no"),
            mapOf("sub-ass-override" to "scale"),
        )
        assertEquals(SubAssOverrideMode.SCALE_ONLY, controller.subAssOverrideMode.value)

        controller.onEngineInitialized(
            UserSettings(subAssOverrideMode = "no"),
            mapOf("sub-ass-override" to "yes"),
        )
        assertEquals(SubAssOverrideMode.FORCE, controller.subAssOverrideMode.value)

        controller.onEngineInitialized(
            UserSettings(subAssOverrideMode = "no"),
            mapOf("sub-ass-override" to "strip"),
        )
        assertEquals(SubAssOverrideMode.FORCE, controller.subAssOverrideMode.value)

        controller.onEngineInitialized(
            UserSettings(subAssOverrideMode = "force"),
            mapOf("sub-ass-override" to "no"),
        )
        assertEquals(SubAssOverrideMode.RESPECT, controller.subAssOverrideMode.value)
    }

    @Test
    fun onConfigChanged_followsSettingsLevelChange() {
        controller.onConfigChanged(
            previousSettings = UserSettings(subAssOverrideMode = "no"),
            newSettings = UserSettings(subAssOverrideMode = "scale"),
            previousUserOptions = emptyMap(),
            newUserOptions = emptyMap(),
        )
        assertEquals(SubAssOverrideMode.SCALE_ONLY, controller.subAssOverrideMode.value)
    }

    @Test
    fun onConfigChanged_untouchedMpvConfKeepsPrecedenceOverGlobalGuiChanges() {
        controller.onEngineInitialized(
            settings = UserSettings(subAssOverrideMode = "no"),
            userOptions = mapOf("sub-ass-override" to "no"),
        )
        controller.onConfigChanged(
            previousSettings = UserSettings(subAssOverrideMode = "no"),
            newSettings = UserSettings(subAssOverrideMode = "scale"),
            previousUserOptions = mapOf("sub-ass-override" to "no"),
            newUserOptions = mapOf("sub-ass-override" to "no"),
        )
        assertEquals(SubAssOverrideMode.RESPECT, controller.subAssOverrideMode.value)
        assertTrue("sub-ass-override" in controller.mpvConfOverriddenKeys.value)
    }

    @Test
    fun mpvConfOverriddenKeys_tracksConfInitChangesGuiOverrideAndSetters() {
        controller.onEngineInitialized(
            settings = UserSettings(),
            userOptions = mapOf(
                "sub-color" to "#FF8CE0FF",
                "sub-ass-override" to "scale",
                "sub-scale-with-window" to "yes",
            ),
        )
        assertEquals(
            setOf("sub-color", "sub-ass-override", "sub-scale-with-window"),
            controller.mpvConfOverriddenKeys.value,
        )

        // Global GUI settings change does NOT override an active mpv.conf entry.
        controller.onConfigChanged(
            previousSettings = UserSettings(subAssOverrideMode = "no"),
            newSettings = UserSettings(subAssOverrideMode = "force"),
            previousUserOptions = mapOf(
                "sub-color" to "#FF8CE0FF",
                "sub-ass-override" to "scale",
                "sub-scale-with-window" to "yes",
            ),
            newUserOptions = mapOf(
                "sub-color" to "#FF8CE0FF",
                "sub-ass-override" to "scale",
                "sub-scale-with-window" to "yes",
            ),
        )
        assertEquals(SubAssOverrideMode.SCALE_ONLY, controller.subAssOverrideMode.value)
        assertEquals(
            setOf("sub-color", "sub-ass-override", "sub-scale-with-window"),
            controller.mpvConfOverriddenKeys.value,
        )

        // Explicit mpv.conf edit adds a new key, removes deleted keys, and preserves untouched keys.
        controller.onConfigChanged(
            previousSettings = UserSettings(subAssOverrideMode = "force"),
            newSettings = UserSettings(subAssOverrideMode = "force"),
            previousUserOptions = mapOf(
                "sub-color" to "#FF8CE0FF",
                "sub-ass-override" to "scale",
                "sub-scale-with-window" to "yes",
            ),
            newUserOptions = mapOf(
                "sub-border-size" to "3.5",
                "sub-ass-override" to "scale",
            ),
        )
        assertEquals(setOf("sub-border-size", "sub-ass-override"), controller.mpvConfOverriddenKeys.value)
        assertEquals(3.5, controller.subtitleBorderSize.value, 0.0)
        assertEquals(SubAssOverrideMode.SCALE_ONLY, controller.subAssOverrideMode.value)

        // Explicit mpv.conf edit to an existing key updates the resolved value.
        controller.onConfigChanged(
            previousSettings = UserSettings(subAssOverrideMode = "force"),
            newSettings = UserSettings(subAssOverrideMode = "force"),
            previousUserOptions = mapOf(
                "sub-border-size" to "3.5",
                "sub-ass-override" to "scale",
            ),
            newUserOptions = mapOf(
                "sub-border-size" to "3.5",
                "sub-ass-override" to "no",
            ),
        )
        assertEquals(setOf("sub-border-size", "sub-ass-override"), controller.mpvConfOverriddenKeys.value)
        assertEquals(SubAssOverrideMode.RESPECT, controller.subAssOverrideMode.value)

        // Runtime in-player setter applies immediately and clears override marker for the mutated property.
        controller.setSubtitleBorderSize(2.0)
        assertEquals(setOf("sub-ass-override"), controller.mpvConfOverriddenKeys.value)
        assertEquals(2.0, controller.subtitleBorderSize.value, 0.0)

        // Unrelated settings change keeps the temporary in-player override intact.
        controller.onConfigChanged(
            previousSettings = UserSettings(subAssOverrideMode = "force"),
            newSettings = UserSettings(subAssOverrideMode = "force", subtitleBorderSize = 1.0),
            previousUserOptions = mapOf(
                "sub-border-size" to "3.5",
                "sub-ass-override" to "no",
            ),
            newUserOptions = mapOf(
                "sub-border-size" to "3.5",
                "sub-ass-override" to "no",
            ),
        )
        assertEquals(2.0, controller.subtitleBorderSize.value, 0.0)
    }

    @Test
    fun mpvConfOverriddenKeys_tracksExtraSubtitleVideoAudioKeysExcludingProtected() {
        controller.onEngineInitialized(
            settings = UserSettings(),
            userOptions = mapOf(
                "sub-font" to "Noto Sans",
                "blend-subtitles" to "yes",
                "scale" to "ewa_lanczos",
                "audio-spdif" to "ac3",
                "vo" to "gpu",
                "ao" to "pulse",
            ),
        )
        assertEquals(
            setOf("sub-font", "blend-subtitles", "scale", "audio-spdif"),
            controller.mpvConfOverriddenKeys.value,
        )

        // In-player subtitle font picker clears only sub-font.
        controller.setSubtitleFont("Roboto")
        assertEquals(
            setOf("blend-subtitles", "scale", "audio-spdif"),
            controller.mpvConfOverriddenKeys.value,
        )

        // Unrelated config change keeps sub-font cleared while untouched extra keys stay active.
        controller.onConfigChanged(
            previousSettings = UserSettings(),
            newSettings = UserSettings(debandStrength = "medium"),
            previousUserOptions = mapOf(
                "sub-font" to "Noto Sans",
                "blend-subtitles" to "yes",
                "scale" to "ewa_lanczos",
                "audio-spdif" to "ac3",
            ),
            newUserOptions = mapOf(
                "sub-font" to "Noto Sans",
                "blend-subtitles" to "yes",
                "scale" to "ewa_lanczos",
                "audio-spdif" to "ac3",
            ),
        )
        assertEquals(
            setOf("blend-subtitles", "scale", "audio-spdif"),
            controller.mpvConfOverriddenKeys.value,
        )
    }

    @Test
    fun secondarySubtitlePositionAndDelay_clampApplyAndReset() {
        controller.registerObservers()
        assertTrue(bridge.isPropertyObserved("secondary-sub-pos", MpvNativeBridge.Format.INT64))
        assertTrue(bridge.isPropertyObserved("secondary-sub-delay", MpvNativeBridge.Format.DOUBLE))

        controller.setSecondarySubPosition(150L)
        assertEquals(100L, controller.secondarySubPositionPercent.value)
        assertEquals(100L, bridge.properties["secondary-sub-pos"])

        controller.setSecondarySubDelay(-12.34)
        assertEquals(-10.0, controller.secondarySubDelaySec.value, 0.001)
        assertEquals(-10.0, bridge.properties["secondary-sub-delay"] as Double, 0.001)

        controller.resetDelays()
        assertEquals(0.0, controller.secondarySubDelaySec.value, 0.001)
        assertEquals(0.0, bridge.properties["secondary-sub-delay"] as Double, 0.001)
    }
}
