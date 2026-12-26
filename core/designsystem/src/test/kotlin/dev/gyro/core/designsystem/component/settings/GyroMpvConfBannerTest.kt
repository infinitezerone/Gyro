package dev.gyro.core.designsystem.component.settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class GyroMpvConfBannerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun emptyKeys_rendersNothing() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                GyroMpvConfBanner(
                    overriddenKeys = emptyList(),
                    subtitle = "Tap to edit",
                )
            }
        }

        composeRule.onNodeWithText("Tap to edit").assertDoesNotExist()
    }

    @Test
    fun nonEmptyKeys_rendersSortedTitleSubtitleAndHandlesClick() {
        var clicked = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = false) {
                GyroMpvConfBanner(
                    overriddenKeys = listOf("sub-scale", "hwdec"),
                    subtitle = "Fallback hint",
                    onClick = { clicked = true },
                )
            }
        }

        val expectedTitle = composeRule.activity.getString(
            R.string.mpv_config_banner_title,
            "hwdec, sub-scale",
        )
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        composeRule.onNodeWithText("Fallback hint").assertIsDisplayed().performClick()
        assertTrue(clicked)
    }
}
