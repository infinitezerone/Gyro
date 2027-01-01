package dev.gyro.feature.player.component.sheet.panels

import dev.gyro.core.model.SettingScope
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.player.PlayerAudioSettingsPanelUiState
import dev.gyro.feature.player.PlayerSettingsHubUiState
import dev.gyro.feature.player.PlayerSpeedSettingsPanelUiState
import kotlin.reflect.KProperty1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSubtitleScopeContractTest {

    @Test
    fun audioGlobalItems_mapToPersistedUserSettings() {
        val globalBacking: Map<AudioSettingItem, List<KProperty1<UserSettings, *>>> = mapOf(
            AudioSettingItem.AUDIO_EFFECTS to listOf(
                UserSettings::nightMode,
                UserSettings::dialogueBoost,
                UserSettings::headphoneCrossfeed,
                UserSettings::equalizerGains,
            ),
            AudioSettingItem.AUDIO_OUTPUT to listOf(
                UserSettings::audioChannelMode,
                UserSettings::stereoDownmix,
                UserSettings::audioNormalizeDownmix,
                UserSettings::audioPassthrough,
            ),
        )
        val declaredGlobals = AudioSettingItem.entries.filter { it.scope == SettingScope.GLOBAL }.toSet()
        assertEquals(declaredGlobals, globalBacking.keys)
        globalBacking.values.forEach { props -> assertTrue(props.isNotEmpty()) }
    }

    @Test
    fun subtitleGlobalItems_mapToPersistedUserSettingsAndGroupHeadersMatch() {
        val globalBacking: Map<SubtitleSettingItem, List<KProperty1<UserSettings, *>>> = mapOf(
            SubtitleSettingItem.SUBTITLE_STYLE to listOf(
                UserSettings::subtitleScale,
                UserSettings::subtitlePositionPercent,
                UserSettings::subAssOverrideMode,
                UserSettings::subtitleColor,
                UserSettings::subtitleBorderSize,
                UserSettings::subtitleBackColor,
            ),
            SubtitleSettingItem.SECONDARY_SUBTITLE_POSITION to listOf(
                UserSettings::secondarySubtitlePositionPercent,
            ),
            SubtitleSettingItem.SUBTITLE_FONTS_ENCODING to listOf(
                UserSettings::subtitleFontFamily,
                UserSettings::subtitleCodepage,
            ),
        )
        val declaredGlobals = SubtitleSettingItem.entries.filter { it.scope == SettingScope.GLOBAL }.toSet()
        assertEquals(declaredGlobals, globalBacking.keys)
        globalBacking.values.forEach { props -> assertTrue(props.isNotEmpty()) }

        // Child items covered by their enclosing card header must match its scope.
        assertEquals(
            SubtitleSettingItem.PRIMARY_SUBTITLE_TRACK.scope,
            SubtitleSettingItem.SECONDARY_SUBTITLE_TRACK.scope,
        )
        assertEquals(
            SubtitleSettingItem.SUBTITLE_STYLE.scope,
            SubtitleSettingItem.SECONDARY_SUBTITLE_POSITION.scope,
        )
    }

    @Test
    fun baselineFields_defaultAndPropagateCleanly() {
        val audio = PlayerAudioSettingsPanelUiState(softwareVolume = 130.0, softwareVolumeBaseline = 130.0)
        assertEquals(130.0, audio.softwareVolumeBaseline, 0.001)

        val speed = PlayerSpeedSettingsPanelUiState(currentSpeed = 1.25f, speedBaseline = 1.25f)
        assertEquals(1.25f, speed.speedBaseline, 0.001f)

        val hub = PlayerSettingsHubUiState(
            currentSpeed = 1.25f,
            speedBaseline = 1.25f,
            softwareVolume = 130.0,
            softwareVolumeBaseline = 130.0,
        )
        assertEquals(1.25f, hub.speedBaseline, 0.001f)
        assertEquals(130.0, hub.softwareVolumeBaseline, 0.001)
    }
}
