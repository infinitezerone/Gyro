package dev.gyro.feature.player.component.sheet.panels

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSettingsSheetContent
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SkipCalibrationPanelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun setCurrentOnIntro_commitsImmediatelyWithoutSaveButton() {
        var savedIntro: SkipRange? = null
        var savedOutro: SkipRange? = null

        composeRule.setContent {
            dev.gyro.core.designsystem.theme.GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 600_000L,
                        currentTimePosMs = 85_000L,
                        skipCalibrationAvailable = true,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSaveSkipCalibration = { intro, outro ->
                            savedIntro = intro
                            savedOutro = outro
                        },
                    ),
                    initialTab = PlayerSheetRoute.SKIP,
                )
            }
        }

        // 片头默认聚焦终点，点击首个「设为当前」应立即保存 0..85_000
        composeRule.onAllNodesWithText(composeRule.activity.getString(PlayerR.string.skip_set_current))
            .onFirst()
            .performClick()

        assertEquals(SkipRange(0L, 85_000L), savedIntro)
        assertEquals(null, savedOutro)
    }

    @Test
    fun switchFocusToStartAndNudge_supportsColdOpenIntroAndSeeks() {
        var savedIntro: SkipRange? = null
        val seekTargets = mutableListOf<Long>()

        composeRule.setContent {
            dev.gyro.core.designsystem.theme.GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 600_000L,
                        currentTimePosMs = 95_000L,
                        skipCalibrationAvailable = true,
                        skipProfile = SkipProfile(
                            scopeKey = "test-series",
                            intro = SkipRange(10_000L, 100_000L),
                            outro = null,
                        ),
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSaveSkipCalibration = { intro, _ -> savedIntro = intro },
                        onSeekToMs = { seekTargets.add(it) },
                    ),
                    initialTab = PlayerSheetRoute.SKIP,
                )
            }
        }

        // 切换到片头起点并点击 +1s，应预览起点帧、更新起点并触发 seek
        composeRule.onAllNodesWithText(composeRule.activity.getString(PlayerR.string.skip_point_start))
            .onFirst()
            .performClick()
        composeRule.onAllNodesWithText(composeRule.activity.getString(PlayerR.string.skip_step_plus_1s))
            .onFirst()
            .performClick()

        assertEquals(SkipRange(11_000L, 100_000L), savedIntro)
        assertEquals(listOf(10_000L, 11_000L), seekTargets)
    }

    @Test
    fun headerClearAction_clearsSkipCalibration() {
        var cleared = false

        composeRule.setContent {
            dev.gyro.core.designsystem.theme.GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 600_000L,
                        skipCalibrationAvailable = true,
                        skipProfile = SkipProfile(
                            scopeKey = "test-series",
                            intro = SkipRange(0L, 90_000L),
                            outro = null,
                        ),
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onClearSkipCalibration = { cleared = true },
                    ),
                    initialTab = PlayerSheetRoute.SKIP,
                )
            }
        }

        composeRule.onNodeWithText(composeRule.activity.getString(PlayerR.string.sheet_action_clear))
            .performClick()

        assertEquals(true, cleared)
    }
}
