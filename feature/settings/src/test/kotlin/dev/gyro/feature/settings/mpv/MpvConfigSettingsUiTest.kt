package dev.gyro.feature.settings.mpv

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.settings.AudioSettingsContent
import dev.gyro.feature.settings.SettingsContent
import dev.gyro.feature.settings.SubtitleSettingsContent
import dev.gyro.feature.settings.VideoRenderingSettingsContent
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class MpvConfigSettingsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun settingsMainRow_showsDefaultThenActiveOptionCount() {
        var count by mutableIntStateOf(0)
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdateAutoResume = {},
                    mpvConfigOptionCount = count,
                )
            }
        }

        val mpvConfTitle = composeRule.activity.getString(R.string.settings_mpv_conf)
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText(mpvConfTitle))

        val defaultLabel = composeRule.activity.getString(R.string.settings_mpv_conf_default)
        composeRule.onNode(hasText(mpvConfTitle) and hasText(defaultLabel)).assertIsDisplayed()

        composeRule.runOnIdle { count = 3 }
        val activeLabel = composeRule.activity.getString(R.string.settings_mpv_conf_active_fmt, 3)
        composeRule.onNode(hasText(mpvConfTitle) and hasText(activeLabel)).assertIsDisplayed()
    }

    @Test
    fun videoRenderingScreen_showsBannerOnlyForVideoUiKeysAndNavigatesOnClick() {
        var keys by mutableStateOf(setOf("vo", "alang", "sub-scale"))
        var navigated = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                VideoRenderingSettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdateHwdec = {},
                    onUpdateHdrOutput = {},
                    onUpdateHighQuality = {},
                    onUpdateVideoScale = {},
                    onUpdateToneMapping = {},
                    onUpdateInterpolation = {},
                    mpvConfOverriddenKeys = keys,
                    onNavigateToMpvConfig = { navigated = true },
                )
            }
        }

        val settingsHint = composeRule.activity.getString(R.string.mpv_config_banner_settings_hint)
        composeRule.onNodeWithText(settingsHint).assertDoesNotExist()

        composeRule.runOnIdle {
            keys = setOf("vo", "scale", "hwdec", "sub-scale")
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "hwdec, scale",
        )
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed().performClick()
        assertTrue(navigated)
    }

    @Test
    fun audioSettingsScreen_showsBannerForAudioUiKeysAndNavigatesOnClick() {
        var navigated = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AudioSettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdatePreferredAudioLanguages = {},
                    onUpdateNightMode = {},
                    onUpdateAudioPassthrough = {},
                    mpvConfOverriddenKeys = setOf("alang", "af", "scale"),
                    onNavigateToMpvConfig = { navigated = true },
                )
            }
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "af, alang",
        )
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed().performClick()
        assertTrue(navigated)
    }

    @Test
    fun subtitleSettingsScreen_showsSingleTopBannerWithoutPerRowBadges() {
        var navigated = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdateSubAutoLoad = {},
                    onUpdatePreferredSubtitleLanguages = {},
                    onUpdateSubtitleScale = {},
                    onUpdateSubtitlePositionPercent = {},
                    onUpdateSubAssOverride = {},
                    mpvConfOverriddenKeys = setOf("blend-subtitles", "sub-codepage", "hwdec"),
                    onNavigateToMpvConfig = { navigated = true },
                )
            }
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "blend-subtitles, sub-codepage",
        )
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed().performClick()
        assertTrue(navigated)
        composeRule.onNodeWithText("mpv.conf").assertDoesNotExist()
    }

    @Test
    fun mpvConfigEditor_showsLiveIgnoredAndOverridingHintsAndAccurateHelp() {
        var uiState by mutableStateOf(MpvConfigEditorUiState(content = MpvConfig.DEFAULT_TEMPLATE))
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                MpvConfigEditorContent(
                    uiState = uiState,
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onContentChange = {},
                    onSave = {},
                    onReset = {},
                    onCopy = {},
                    onHelp = {},
                    onInsertPreset = {},
                    onConfirmReset = {},
                    onDismissResetDialog = {},
                    onConfirmDiscard = {},
                    onDismissDiscardDialog = {},
                    onDismissHelpDialog = {},
                )
            }
        }

        val ignoredPrefix = composeRule.activity.getString(R.string.mpv_config_editor_ignored_fmt, "vo")
        val overridingPrefix = composeRule.activity.getString(R.string.mpv_config_editor_overriding_fmt, "hwdec, scale")
        composeRule.onNodeWithText(ignoredPrefix).assertDoesNotExist()
        composeRule.onNodeWithText(overridingPrefix).assertDoesNotExist()

        composeRule.runOnIdle {
            uiState = uiState.copy(
                content = "vo=gpu\nscale=ewa_lanczos\nhwdec=no\n",
                showHelpDialog = true,
            )
        }

        composeRule.onNodeWithText(ignoredPrefix).assertIsDisplayed()
        composeRule.onNodeWithText(overridingPrefix).assertIsDisplayed()
        val helpDesc = composeRule.activity.getString(R.string.mpv_config_help_desc)
        composeRule.onNodeWithText(helpDesc).assertIsDisplayed()
    }
}
