package dev.gyro.core.designsystem.component.settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.BuiltInSubtitleStylePresets
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleStylePreset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SubtitleStyleFormTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun overrideModeSelection_invokesCallbackWithExpectedMode() {
        var selectedMode = SubAssOverrideMode.RESPECT
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                SubtitleStyleForm(
                    scaleApplies = true,
                    styleApplies = true,
                    styleHint = null,
                    overrideMode = selectedMode,
                    onSetOverrideMode = { selectedMode = it },
                    onApplyPreset = {},
                    scale = 1.0,
                    onSetScale = {},
                    pos = 100L,
                    onSetPos = {},
                    colorHex = SUBTITLE_COLOR_WHITE,
                    onSetColor = {},
                    borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
                    onSetBorderSize = {},
                    backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
                    onSetBackColor = {},
                )
            }
        }

        val scaleLabel = composeRule.activity.getString(R.string.sub_ass_mode_scale)
        val forceLabel = composeRule.activity.getString(R.string.sub_ass_mode_force)

        composeRule.onNodeWithText(scaleLabel).performClick()
        assertEquals(SubAssOverrideMode.SCALE_ONLY, selectedMode)

        composeRule.onNodeWithText(forceLabel).performClick()
        assertEquals(SubAssOverrideMode.FORCE, selectedMode)
    }

    @Test
    fun styleAppliesToggle_showsOrHidesStyleSectionsAndMpvBadge() {
        var styleApplies by mutableStateOf(false)
        var overriddenKeys by mutableStateOf(emptySet<String>())
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SubtitleStyleForm(
                        scaleApplies = true,
                        styleApplies = styleApplies,
                        styleHint = null,
                        overrideMode = SubAssOverrideMode.RESPECT,
                        onSetOverrideMode = {},
                        onApplyPreset = {},
                        scale = 1.0,
                        onSetScale = {},
                        pos = 100L,
                        onSetPos = {},
                        colorHex = SUBTITLE_COLOR_WHITE,
                        onSetColor = {},
                        borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
                        onSetBorderSize = {},
                        backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
                        onSetBackColor = {},
                        mpvConfOverriddenKeys = overriddenKeys,
                    )
                }
            }
        }

        val presetsTitle = composeRule.activity.getString(R.string.sub_style_presets_title)
        val posTitle = composeRule.activity.getString(R.string.sub_pos_title)

        composeRule.onNodeWithText(presetsTitle).assertDoesNotExist()
        composeRule.onNodeWithText(posTitle).assertDoesNotExist()
        composeRule.onNodeWithText("mpv.conf").assertDoesNotExist()

        composeRule.runOnIdle {
            styleApplies = true
            overriddenKeys = setOf("sub-ass-override")
        }

        composeRule.onNodeWithText("mpv.conf").assertIsDisplayed()
        composeRule.onNodeWithText(presetsTitle).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(posTitle).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun clickingBuiltInPreset_dispatchesMatchingPreset() {
        var appliedPreset: SubtitleStylePreset? = null
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SubtitleStyleForm(
                        scaleApplies = true,
                        styleApplies = true,
                        styleHint = null,
                        overrideMode = SubAssOverrideMode.FORCE,
                        onSetOverrideMode = {},
                        onApplyPreset = { appliedPreset = it },
                        scale = 1.0,
                        onSetScale = {},
                        pos = 100L,
                        onSetPos = {},
                        colorHex = SUBTITLE_COLOR_WHITE,
                        onSetColor = {},
                        borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
                        onSetBorderSize = {},
                        backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
                        onSetBackColor = {},
                    )
                }
            }
        }

        val cinemaLabel = composeRule.activity.getString(R.string.sub_style_preset_cinema_yellow)
        composeRule.onNodeWithText(cinemaLabel).performScrollTo().performClick()
        assertEquals(BuiltInSubtitleStylePresets.ID_CINEMA_YELLOW, appliedPreset?.id)
    }

    @Test
    fun showAppearanceDetailsFalse_hidesColorBorderAndBackColor() {
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SubtitleStyleForm(
                        scaleApplies = true,
                        styleApplies = true,
                        styleHint = null,
                        overrideMode = SubAssOverrideMode.FORCE,
                        onSetOverrideMode = {},
                        onApplyPreset = {},
                        scale = 1.0,
                        onSetScale = {},
                        pos = 100L,
                        onSetPos = {},
                        colorHex = SUBTITLE_COLOR_WHITE,
                        onSetColor = {},
                        borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
                        onSetBorderSize = {},
                        backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
                        onSetBackColor = {},
                        showAppearanceDetails = false,
                    )
                }
            }
        }

        val colorTitle = composeRule.activity.getString(R.string.sub_color_title)
        val borderTitle = composeRule.activity.getString(R.string.sub_border_title)
        val backTitle = composeRule.activity.getString(R.string.sub_back_color_title)

        composeRule.onNodeWithText(colorTitle).assertDoesNotExist()
        composeRule.onNodeWithText(borderTitle).assertDoesNotExist()
        composeRule.onNodeWithText(backTitle).assertDoesNotExist()
    }

    @Test
    fun showOverrideSelectorFalse_hidesAssOverrideControls() {
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                SubtitleStyleForm(
                    scaleApplies = true,
                    styleApplies = true,
                    styleHint = null,
                    overrideMode = SubAssOverrideMode.RESPECT,
                    onSetOverrideMode = {},
                    onApplyPreset = {},
                    scale = 1.0,
                    onSetScale = {},
                    pos = 100L,
                    onSetPos = {},
                    colorHex = SUBTITLE_COLOR_WHITE,
                    onSetColor = {},
                    borderSize = SUBTITLE_BORDER_SIZE_DEFAULT,
                    onSetBorderSize = {},
                    backColorHex = SUBTITLE_BACK_COLOR_TRANSPARENT,
                    onSetBackColor = {},
                    showOverrideSelector = false,
                    showAppearanceDetails = false,
                )
            }
        }

        val overrideTitle = composeRule.activity.getString(R.string.sub_ass_override_mode_title)
        composeRule.onNodeWithText(overrideTitle).assertDoesNotExist()
    }
}
