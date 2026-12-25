package dev.gyro.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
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
import dev.gyro.core.model.RENDER_BACKEND_GPU_NEXT
import dev.gyro.core.model.TONE_MAPPING_SPLINE
import dev.gyro.core.model.UserSettings
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DebugMenuUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun settingsMainScreen_showsAlwaysVisibleAdvancedEntry() {
        var navigated = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdateAutoResume = {},
                    onNavigateToDebugMenu = { navigated = true },
                )
            }
        }

        val advancedLabel = composeRule.activity.getString(R.string.settings_debug_menu_title)
        val list = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        list.performScrollToNode(hasText(advancedLabel))
        composeRule.onNodeWithText(advancedLabel).assertIsDisplayed().performClick()
        assertTrue(navigated)
    }

    @Test
    fun aboutScreen_hidesDebugMenuEntryEvenAfterRepeatedVersionTaps() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AboutContent(
                    settings = UserSettings(developerOptionsEnabled = true),
                    appVersionName = "1.0.6-rc.2",
                    onBack = {},
                )
            }
        }

        val versionLabel = composeRule.activity.getString(R.string.settings_app_version)
        val advancedLabel = composeRule.activity.getString(R.string.settings_debug_menu_title)
        val list = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))

        list.performScrollToNode(hasText(versionLabel))
        repeat(3) {
            composeRule.onNodeWithText(versionLabel).performClick()
        }
        composeRule.onNodeWithText(advancedLabel).assertDoesNotExist()
    }

    @Test
    fun aboutScreen_rendersEditionBadgeAndReportsUrls() {
        val openedUrls = mutableListOf<String>()
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AboutContent(
                    settings = UserSettings(),
                    appVersionName = "1.0.6-rc.1",
                    aiSubtitlesEnabled = true,
                    onBack = {},
                    onOpenUrl = { openedUrls.add(it) },
                )
            }
        }

        val list = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        val releasesLabel = composeRule.activity.getString(R.string.about_releases)
        val repoLabel = composeRule.activity.getString(R.string.about_source_code)
        val aiBadge = composeRule.activity.getString(R.string.about_edition_ai)

        composeRule.onNodeWithText(aiBadge).assertIsDisplayed()
        list.performScrollToNode(hasText(releasesLabel))
        composeRule.onNodeWithText(releasesLabel).performClick()
        assertTrue(openedUrls.contains("https://github.com/infinitezerone/Gyro/releases"))

        list.performScrollToNode(hasText(repoLabel))
        composeRule.onNodeWithText(repoLabel).performClick()
        assertTrue(openedUrls.contains("https://github.com/infinitezerone/Gyro"))
    }

    @Test
    fun debugMenu_rendersIntroExperimentalAndMpvSectionsWithoutHideAction() {
        var resetClicked = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                DebugMenuContent(
                    settings = UserSettings(
                        renderBackend = RENDER_BACKEND_GPU_NEXT,
                        toneMappingAlgorithm = TONE_MAPPING_SPLINE,
                        inverseToneMapping = true,
                    ),
                    onBack = {},
                    onNavigateToMpvConfig = {},
                    onUpdateRenderBackend = {},
                    onUpdateToneMapping = {},
                    onUpdateInverseToneMapping = {},
                    onResetExperimentalRendering = { resetClicked = true },
                )
            }
        }

        val list = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        val introLabel = composeRule.activity.getString(R.string.settings_debug_menu_intro)
        val diagnosticsLabel = composeRule.activity.getString(R.string.settings_diagnostics)
        val verboseLabel = composeRule.activity.getString(R.string.diagnostics_verbose_title)
        val experimentalHeader = composeRule.activity.getString(R.string.settings_debug_menu_section_experimental)
        val mpvHeader = composeRule.activity.getString(R.string.settings_debug_menu_section_mpv)
        val resetLabel = composeRule.activity.getString(R.string.settings_debug_menu_reset_experimental)
        val hideLabel = composeRule.activity.getString(R.string.settings_debug_menu_hide)

        composeRule.onNodeWithText(introLabel).assertIsDisplayed()
        composeRule.onNodeWithText(diagnosticsLabel).assertDoesNotExist()
        composeRule.onNodeWithText(verboseLabel).assertDoesNotExist()
        composeRule.onNodeWithText(experimentalHeader).assertIsDisplayed()
        list.performScrollToNode(hasText(resetLabel))
        composeRule.onNodeWithText(resetLabel).performClick()
        assertTrue(resetClicked)

        list.performScrollToNode(hasText(mpvHeader))
        composeRule.onNodeWithText(mpvHeader).assertIsDisplayed()
        composeRule.onNodeWithText(hideLabel).assertDoesNotExist()
    }

    @Test
    fun videoRenderingSettings_hidesExperimentalAndPerVideoKnobs() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                VideoRenderingSettingsContent(
                    settings = UserSettings(renderBackend = RENDER_BACKEND_GPU_NEXT),
                    onBack = {},
                    onUpdateHwdec = {},
                    onUpdateHdrOutput = {},
                    onUpdateHighQuality = {},
                )
            }
        }

        val backendLabel = composeRule.activity.getString(R.string.settings_engine_render_backend)
        val toneLabel = composeRule.activity.getString(R.string.stats_tone_mapping)
        val inverseToneLabel = composeRule.activity.getString(R.string.settings_inverse_tone_mapping)
        val interpolationLabel = composeRule.activity.getString(R.string.settings_interpolation)
        val debandLabel = composeRule.activity.getString(R.string.settings_deband)
        val deinterlaceLabel = composeRule.activity.getString(R.string.settings_deinterlace)

        composeRule.onNodeWithText(backendLabel).assertDoesNotExist()
        composeRule.onNodeWithText(toneLabel).assertDoesNotExist()
        composeRule.onNodeWithText(inverseToneLabel).assertDoesNotExist()
        composeRule.onNodeWithText(interpolationLabel).assertDoesNotExist()
        composeRule.onNodeWithText(debandLabel).assertDoesNotExist()
        composeRule.onNodeWithText(deinterlaceLabel).assertDoesNotExist()
    }

    @Test
    fun audioSettings_hidesInPlayerControlsAndKeepsOutputOptions() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AudioSettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdatePreferredAudioLanguages = {},
                    onUpdateAudioPassthrough = {},
                )
            }
        }

        val eqLabel = composeRule.activity.getString(R.string.audio_equalizer)
        val nightLabel = composeRule.activity.getString(R.string.audio_loudness_leveling)
        val normalizeLabel = composeRule.activity.getString(R.string.audio_normalize_downmix)
        val downmixLabel = composeRule.activity.getString(R.string.hub_stereo_downmix)
        val passthroughLabel = composeRule.activity.getString(R.string.hub_audio_passthrough)

        composeRule.onNodeWithText(eqLabel).assertDoesNotExist()
        composeRule.onNodeWithText(nightLabel).assertDoesNotExist()
        composeRule.onNodeWithText(normalizeLabel).assertDoesNotExist()
        composeRule.onNodeWithText(downmixLabel).assertIsDisplayed()
        composeRule.onNodeWithText(passthroughLabel).assertIsDisplayed()
    }
}
