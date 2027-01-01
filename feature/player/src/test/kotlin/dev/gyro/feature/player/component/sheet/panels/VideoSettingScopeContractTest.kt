package dev.gyro.feature.player.component.sheet.panels

import dev.gyro.core.model.SettingScope
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.player.PlayerSettingsHubUiState
import dev.gyro.feature.player.PlayerVideoSettingsPanelUiState
import kotlin.reflect.KProperty1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSettingScopeContractTest {

    @Test
    fun videoSettingItems_haveBackingGlobalUserSettingsAndConsistentGroupScopes() {
        // Every GLOBAL video item must map to real persisted UserSettings properties.
        val globalBacking: Map<VideoSettingItem, List<KProperty1<UserSettings, *>>> = mapOf(
            VideoSettingItem.DEBAND to listOf(UserSettings::deband, UserSettings::debandStrength),
            VideoSettingItem.DEINTERLACE to listOf(UserSettings::deinterlace),
            VideoSettingItem.AMBIENT_MODE to listOf(UserSettings::ambientMode),
        )
        val declaredGlobals = VideoSettingItem.entries.filter { it.scope == SettingScope.GLOBAL }.toSet()
        assertEquals(declaredGlobals, globalBacking.keys)
        globalBacking.values.forEach { props -> assertTrue(props.isNotEmpty()) }

        // Child item covered by parent section header must share the header's scope.
        assertEquals(VideoSettingItem.RESIZE_MODE.scope, VideoSettingItem.VIDEO_HFLIP.scope)
    }

    @Test
    fun hasColorModifications_comparesAgainstBaselineNotZero() {
        val panelBaseline = PlayerVideoSettingsPanelUiState(
            brightness = 15,
            contrast = -5,
            saturation = 10,
            brightnessBaseline = 15,
            contrastBaseline = -5,
            saturationBaseline = 10,
        )
        assertFalse(panelBaseline.hasColorModifications)
        assertTrue(panelBaseline.copy(brightness = 0).hasColorModifications)

        val hubBaseline = PlayerSettingsHubUiState(
            brightness = 15,
            contrast = -5,
            saturation = 10,
            brightnessBaseline = 15,
            contrastBaseline = -5,
            saturationBaseline = 10,
        )
        assertFalse(hubBaseline.hasColorModifications)
        assertTrue(hubBaseline.copy(saturation = 20).hasColorModifications)
    }
}
