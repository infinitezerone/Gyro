package dev.gyro.feature.settings.mpv

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.MpvRejectedOption
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.settings.AudioSettingsContent
import dev.gyro.feature.settings.DebugMenuContent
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
    fun debugMenuRow_showsDefaultThenActiveOptionCountAndHiddenFromMainSettings() {
        var keys by mutableStateOf(emptySet<String>())
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                DebugMenuContent(
                    settings = UserSettings(),
                    mpvConfOverriddenKeys = keys,
                    onBack = {},
                    onNavigateToMpvConfig = {},
                    onUpdateRenderBackend = {},
                    onUpdateToneMapping = {},
                    onUpdateInverseToneMapping = {},
                    onResetExperimentalRendering = {},
                    onHideDebugMenu = {},
                )
            }
        }

        val mpvConfTitle = composeRule.activity.getString(R.string.settings_mpv_conf)
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText(mpvConfTitle))

        composeRule.onNode(hasText(mpvConfTitle)).assertIsDisplayed()

        composeRule.runOnIdle { keys = setOf("vo", "hwdec", "scale") }
        val activeLabel = composeRule.activity.getString(R.string.settings_mpv_conf_active_fmt, 3)
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText(mpvConfTitle))
        composeRule.onNode(hasText(mpvConfTitle) and hasText(activeLabel)).assertIsDisplayed()
    }

    @Test
    fun settingsMainScreen_hidesMpvConfRow() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SettingsContent(
                    settings = UserSettings(),
                    onBack = {},
                    onUpdateAutoResume = {},
                )
            }
        }

        val mpvConfTitle = composeRule.activity.getString(R.string.settings_mpv_conf)
        composeRule.onNodeWithText(mpvConfTitle).assertDoesNotExist()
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
        composeRule.onNodeWithContentDescription(
            composeRule.activity.getString(R.string.mpv_config_diagnostics_badge_cd, 1),
        ).assertDoesNotExist()
        composeRule.onNodeWithText(ignoredPrefix).assertDoesNotExist()
        composeRule.onNodeWithText(overridingPrefix).assertDoesNotExist()

        composeRule.runOnIdle {
            uiState = uiState.copy(
                content = "[hdr]\nvo=gpu\nscale=ewa_lanczos\nhwdec=no\nglsl-shaders-append=a.glsl\nglsl-shaders-append=b.glsl\n",
            )
        }

        val diagnosticsBadge = composeRule.activity.getString(R.string.mpv_config_diagnostics_badge_cd, 5)
        composeRule.onNodeWithContentDescription(diagnosticsBadge).assertIsDisplayed().performClick()

        val sectionsHint = composeRule.activity.getString(R.string.mpv_config_editor_sections_fmt, "[hdr]")
        val repeatedListHint = composeRule.activity.getString(
            R.string.mpv_config_editor_repeated_list_fmt,
            "glsl-shaders-append",
        )
        composeRule.onNodeWithText(ignoredPrefix).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(overridingPrefix).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(sectionsHint).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(repeatedListHint).performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle {
            uiState = uiState.copy(showHelpDialog = true)
        }
        val helpDesc = composeRule.activity.getString(R.string.mpv_config_help_desc)
        composeRule.onNodeWithText(helpDesc).assertIsDisplayed()
    }

    @Test
    fun mpvConfigEditor_commentProtectedFixCommentsLineAndClearsErrorHint() {
        var uiState by mutableStateOf(MpvConfigEditorUiState(content = "vo=gpu\nscale=ewa_lanczos\n"))
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                MpvConfigEditorContent(
                    uiState = uiState,
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onContentChange = { updated -> uiState = uiState.copy(content = updated, isModified = true) },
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

        val diagnosticsBadge = composeRule.activity.getString(R.string.mpv_config_diagnostics_badge_cd, 2)
        val ignoredHint = composeRule.activity.getString(R.string.mpv_config_editor_ignored_fmt, "vo")
        val fixButton = composeRule.activity.getString(R.string.mpv_config_fix_comment_protected)
        composeRule.onNodeWithContentDescription(diagnosticsBadge).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(ignoredHint).assertIsDisplayed()
        composeRule.onNodeWithText(fixButton).assertIsDisplayed().performClick()

        composeRule.runOnIdle {
            assertTrue(uiState.content.startsWith("# vo=gpu"))
        }
        composeRule.onNodeWithText(ignoredHint).assertDoesNotExist()
    }

    @Test
    fun mpvConfigEditor_presetDialogInsertsSelectedPreset() {
        var uiState by mutableStateOf(MpvConfigEditorUiState(content = "deband=yes"))
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                MpvConfigEditorContent(
                    uiState = uiState,
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onContentChange = { updated -> uiState = uiState.copy(content = updated, isModified = true) },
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

        val presetsButton = composeRule.activity.getString(R.string.mpv_config_quick_presets)
        val nasTitle = composeRule.activity.getString(R.string.mpv_config_preset_nas_title)
        composeRule.onNodeWithContentDescription(presetsButton).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(nasTitle).performScrollTo().assertIsDisplayed().performClick()

        composeRule.runOnIdle {
            assertTrue(uiState.content.contains("demuxer-max-bytes=150MiB"))
            assertTrue(uiState.content.contains("demuxer-readahead-secs=30"))
        }
    }

    @Test
    fun mpvConfigEditor_surfacesRuntimeRejectedOptionsAndClearsWhenCommented() {
        var uiState by mutableStateOf(
            MpvConfigEditorUiState(
                content = "deband-thresholds=48\nscale=spline36\n",
                runtimeRejectedOptions = listOf(
                    MpvRejectedOption(key = "deband-thresholds", value = "48", errorCode = -4),
                ),
            ),
        )
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                MpvConfigEditorContent(
                    uiState = uiState,
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onContentChange = { updated -> uiState = uiState.copy(content = updated, isModified = true) },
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

        val diagnosticsBadge2 = composeRule.activity.getString(R.string.mpv_config_diagnostics_badge_cd, 2)
        val diagnosticsBadge1 = composeRule.activity.getString(R.string.mpv_config_diagnostics_badge_cd, 1)
        val unknownReason = composeRule.activity.getString(R.string.mpv_config_reject_unknown)
        val expectedHint = composeRule.activity.getString(
            R.string.mpv_config_editor_rejected_fmt,
            "deband-thresholds=48 ($unknownReason)",
        )
        composeRule.onNodeWithContentDescription(diagnosticsBadge2).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(expectedHint).assertIsDisplayed()

        composeRule.runOnIdle {
            uiState = uiState.copy(content = "# deband-thresholds=48\n# scale=spline36\n")
        }
        composeRule.onNodeWithText(expectedHint).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(diagnosticsBadge2).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(diagnosticsBadge1).assertDoesNotExist()
    }
}
