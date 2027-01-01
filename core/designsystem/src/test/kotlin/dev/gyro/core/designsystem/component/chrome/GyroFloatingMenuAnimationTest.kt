package dev.gyro.core.designsystem.component.chrome
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.theme.GyroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class GyroFloatingMenuAnimationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun closingWhileEnteringKeepsContentUntilExitAnimationEnds() {
        composeRule.mainClock.autoAdvance = false
        var expanded by mutableStateOf(true)
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                GyroFloatingMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    Text(text = MENU_ITEM)
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(60L)
        composeRule.onNodeWithText(MENU_ITEM).assertExists()

        // Closing before the enter animation ends: content must still be there (a real exit animation), not removed immediately.
        expanded = false
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(20L)
        composeRule.onNodeWithText(MENU_ITEM).assertExists()

        // Remove the window only after the exit animation finishes.
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.onNodeWithText(MENU_ITEM).assertDoesNotExist()
    }

    @Test
    fun reopenedMenuStaysComposed() {
        composeRule.mainClock.autoAdvance = false
        var expanded by mutableStateOf(true)
        composeRule.setContent {
            GyroTheme(darkTheme = true) {
                GyroFloatingMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    Text(text = MENU_ITEM)
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(60L)
        expanded = false
        composeRule.mainClock.advanceTimeByFrame()
        expanded = true
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText(MENU_ITEM).assertIsDisplayed()
    }

    private companion object {
        const val MENU_ITEM = "menu-item"
    }
}
