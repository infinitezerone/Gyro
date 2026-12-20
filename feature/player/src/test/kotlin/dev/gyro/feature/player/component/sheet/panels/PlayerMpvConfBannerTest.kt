package dev.gyro.feature.player.component.sheet.panels

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.feature.player.PlayerAudioSettingsPanelUiState
import dev.gyro.feature.player.PlayerSubtitleSettingsPanelUiState
import dev.gyro.feature.player.PlayerVideoSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PlayerMpvConfBannerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun subtitlePanel_showsTopBannerForSubtitleKeysWithoutPerRowBadges() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        mpvConfOverriddenKeys = setOf("sub-font", "blend-subtitles", "sub-codepage", "hwdec"),
                    ),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "blend-subtitles, sub-codepage, sub-font",
        )
        val playerHint = composeRule.activity.getString(R.string.mpv_config_banner_player_hint)
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        composeRule.onNodeWithText(playerHint).assertIsDisplayed()
        composeRule.onNodeWithText("mpv.conf").assertDoesNotExist()
    }

    @Test
    fun videoPanel_showsTopBannerOnlyForVideoKeys() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                VideoSettingsPanelContent(
                    state = PlayerVideoSettingsPanelUiState(
                        mpvConfOverriddenKeys = setOf("interpolation", "hwdec", "scale", "vo", "sub-scale"),
                    ),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "hwdec, interpolation, scale",
        )
        val playerHint = composeRule.activity.getString(R.string.mpv_config_banner_player_hint)
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        composeRule.onNodeWithText(playerHint).assertIsDisplayed()
    }

    @Test
    fun audioPanel_showsTopBannerOnlyForAudioKeys() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AudioSettingsPanelContent(
                    state = PlayerAudioSettingsPanelUiState(
                        mpvConfOverriddenKeys = setOf("audio-spdif", "af", "alang", "ao", "scale"),
                    ),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "af, alang, audio-spdif",
        )
        val playerHint = composeRule.activity.getString(R.string.mpv_config_banner_player_hint)
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        composeRule.onNodeWithText(playerHint).assertIsDisplayed()
    }
}
