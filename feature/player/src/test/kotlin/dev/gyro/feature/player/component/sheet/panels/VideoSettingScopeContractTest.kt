package dev.gyro.feature.player.component.sheet.panels

import dev.gyro.core.model.SettingScope
import dev.gyro.feature.player.PlayerSettingsHubUiState
import dev.gyro.feature.player.PlayerVideoSettingsPanelUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSettingScopeContractTest {

    @Test
    fun videoSettingItems_matchDeclaredScopes() {
        val expected = mapOf(
            VideoSettingItem.RESIZE_MODE to SettingScope.SESSION,
            VideoSettingItem.VIDEO_HFLIP to SettingScope.SESSION,
            VideoSettingItem.EDITIONS to SettingScope.FILE,
            VideoSettingItem.HWDEC to SettingScope.SESSION,
            VideoSettingItem.COLOR_CALIBRATION to SettingScope.SESSION,
            VideoSettingItem.GLSL_SHADERS to SettingScope.SESSION,
            VideoSettingItem.DEBAND to SettingScope.GLOBAL,
            VideoSettingItem.DEINTERLACE to SettingScope.GLOBAL,
            VideoSettingItem.AMBIENT_MODE to SettingScope.GLOBAL,
        )
        assertEquals(expected.keys, VideoSettingItem.entries.toSet())
        expected.forEach { (item, scope) ->
            assertEquals("Unexpected scope for $item", scope, item.scope)
        }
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
