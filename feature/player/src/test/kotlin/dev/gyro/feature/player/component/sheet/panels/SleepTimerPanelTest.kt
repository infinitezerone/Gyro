package dev.gyro.feature.player.component.sheet.panels

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.feature.player.PlayerSettingsHubUiState
import dev.gyro.feature.player.PlayerSheetPanelStates
import dev.gyro.feature.player.PlayerSleepTimerUiState
import dev.gyro.feature.player.component.sheet.PlayerSettingsSheetContent
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SleepTimerPanelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sleepTimerHubRow_navigatesToLevel2ListAndDispatchesCustomSheetOpen() {
        var openCustomCount = 0
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    panelStates = PlayerSheetPanelStates(
                        settingsHub = MutableStateFlow(
                            PlayerSettingsHubUiState(
                                sleepTimerMode = SleepTimerMode.AfterDuration(900L),
                                sleepTimerSecondsRemaining = 900L,
                            ),
                        ),
                        sleepTimer = MutableStateFlow(
                            PlayerSleepTimerUiState(
                                mode = SleepTimerMode.AfterDuration(900L),
                                secondsRemaining = 900L,
                            ),
                        ),
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onOpenCustomSleepTimer = { openCustomCount++ },
                    ),
                    statsOverlayEnabled = false,
                    initialTab = PlayerSheetRoute.SETTINGS_HUB,
                )
            }
        }

        val timerTitle = composeRule.activity.getString(R.string.sleep_timer_title)
        composeRule.onNodeWithText(timerTitle).performScrollTo().performClick()

        val customRow = composeRule.activity.getString(R.string.sleep_timer_custom)
        composeRule.onNodeWithText(customRow).assertExists().performScrollTo().performClick()
        assertEquals(1, openCustomCount)
    }

    @Test
    fun sleepTimerPresets_dispatchExpectedCallbacks() {
        val selectedMinutes = mutableListOf<Int>()
        var endOfEpisodeCount = 0

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    panelStates = PlayerSheetPanelStates(
                        sleepTimer = MutableStateFlow(PlayerSleepTimerUiState()),
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSetSleepTimer = { selectedMinutes.add(it) },
                        onSetSleepTimerEndOfEpisode = { endOfEpisodeCount++ },
                    ),
                    statsOverlayEnabled = false,
                    initialTab = PlayerSheetRoute.SLEEP_TIMER,
                )
            }
        }

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sleep_timer_15m)).performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sleep_timer_30m)).performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sleep_timer_60m)).performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sleep_timer_off)).performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sleep_timer_end_of_episode)).performClick()

        assertEquals(listOf(15, 30, 60, 0), selectedMinutes)
        assertTrue(endOfEpisodeCount == 1)
    }

    @Test
    fun customWheelSheet_selectsCustomHoursAndMinutes_andDispatchesMinutes() {
        var appliedMinutes: Int? = null

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SleepTimerCustomWheelSheet(
                    initialMinutes = 45,
                    onDismiss = {},
                    onConfirm = { appliedMinutes = it },
                )
            }
        }

        val startLabel = composeRule.activity.getString(R.string.action_start_timer)

        // Tap 01 hours 46 minutes (106 minutes) and confirm
        composeRule.onAllNodesWithText("01").onFirst().performClick()
        composeRule.onNodeWithText("46").performClick()
        composeRule.onNodeWithText(
            composeRule.activity.getString(R.string.sleep_timer_custom_approx_hours_mins, 1, 46),
        ).assertExists()

        composeRule.onNodeWithText(startLabel).assertIsEnabled().performClick()
        assertEquals(106, appliedMinutes)
    }

    @Test
    fun customWheelSheet_zeroTotalDisablesStartButton() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SleepTimerCustomWheelSheet(
                    initialMinutes = 1,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }

        // Starts at 00 hours 01 minute; tapping "00" up brings the total to 0, so "Start timer" should be disabled
        composeRule.onAllNodesWithText("00").onLast().performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_start_timer))
            .assertIsNotEnabled()
    }
}
