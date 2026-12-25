package dev.gyro.feature.player.component

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.PlayerScrubState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PlayerBottomBarTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun nextButton_hiddenWhenUnavailableAndTriggersCallbackWhenShown() {
        var showNext by mutableStateOf(false)
        var nextClicks = 0
        val scrubState = PlayerScrubState()

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerBottomBar(
                    isVisible = true,
                    isPlaying = true,
                    timePosMs = { 10_000L },
                    durationMs = { 60_000L },
                    bufferedPosMs = { 30_000L },
                    speed = 1.0f,
                    resizeMode = ResizeMode.FIT,
                    scrubState = scrubState,
                    onTogglePlayPause = {},
                    onSeekToFraction = {},
                    onOpenSheetTab = {},
                    onToggleOrientation = {},
                    showNextButton = showNext,
                    onPlayNext = { nextClicks++ },
                )
            }
        }

        val nextCd = composeRule.activity.getString(R.string.cd_next_video)
        composeRule.onNodeWithContentDescription(nextCd).assertDoesNotExist()

        composeRule.runOnIdle { showNext = true }
        composeRule.onNodeWithContentDescription(nextCd).assertIsDisplayed().performClick()
        assertEquals(1, nextClicks)
    }
}
