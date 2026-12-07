package dev.gyro.feature.player.component.sheet.panels

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSettingsSheetContent
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.VIDEO_RANGE_SLIDER_TEST_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AbLoopPanelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun markAAndB_dispatchesExpectedTimestamps() {
        var pointA: Long? = null
        var pointB: Long? = null

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 120_000L,
                        currentTimePosMs = 25_000L,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSetAbLoopA = { pointA = it; true },
                        onSetAbLoopB = { pointB = it; true },
                    ),
                    initialTab = PlayerSheetRoute.AB_LOOP,
                )
            }
        }

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.ab_loop_mark_a)).performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.ab_loop_mark_b)).performClick()

        assertEquals(25_000L, pointA)
        assertEquals(25_000L, pointB)
    }

    @Test
    fun timelineSlider_supportsDirectSeekAndUpdateOnClick() {
        var pointA: Long? = null
        val seeks = mutableListOf<Long>()

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 100_000L,
                        currentTimePosMs = 20_000L,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSetAbLoopA = { pointA = it; true },
                        onSeekToMs = { seeks.add(it) },
                    ),
                    initialTab = PlayerSheetRoute.AB_LOOP,
                )
            }
        }

        composeRule.onNodeWithTag(VIDEO_RANGE_SLIDER_TEST_TAG).performTouchInput {
            click(center)
        }

        assertTrue((pointA ?: -1L) in 45_000L..55_000L)
        assertEquals(listOf(pointA), seeks)
    }

    @Test
    fun loopDurationAndNudgeAndHeaderClear_workAsExpected() {
        var pointA: Long? = null
        var cleared = false
        val seeks = mutableListOf<Long>()

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 120_000L,
                        currentTimePosMs = 30_000L,
                        abLoopASeconds = 10.0,
                        abLoopBSeconds = 25.0,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSetAbLoopA = { pointA = it; true },
                        onSeekToMs = { seeks.add(it) },
                        onClearAbLoop = { cleared = true },
                    ),
                    initialTab = PlayerSheetRoute.AB_LOOP,
                )
            }
        }

        // 显示循环时长 00:15
        composeRule.onNodeWithText(
            composeRule.activity.getString(PlayerR.string.ab_loop_duration_fmt, "00:15"),
        ).assertExists()

        // 默认聚焦 A 点，点击 -1s 应调整为 9_000ms 并 seek
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.ab_loop_step_minus_1s))
            .performClick()
        assertEquals(9_000L, pointA)
        assertEquals(listOf(9_000L), seeks)

        // 点击顶栏「清除」
        composeRule.onNodeWithText(composeRule.activity.getString(PlayerR.string.sheet_action_clear))
            .performClick()
        assertEquals(true, cleared)
    }

    @Test
    fun rejectedSliderCommit_clearsDragPreviewAndDoesNotSeek() {
        val seeks = mutableListOf<Long>()

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                PlayerSettingsSheetContent(
                    state = PlayerSheetUiState(
                        durationMs = 100_000L,
                        currentTimePosMs = 20_000L,
                        abLoopASeconds = 10.0,
                        abLoopBSeconds = 25.0,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSetAbLoopA = { false },
                        onSeekToMs = { seeks.add(it) },
                    ),
                    initialTab = PlayerSheetRoute.AB_LOOP,
                )
            }
        }

        // 拖动 A 点到 50s 但被拒绝（返回 false）：不应触发 seek，且读数回弹回 00:10
        composeRule.onNodeWithTag(VIDEO_RANGE_SLIDER_TEST_TAG).performTouchInput {
            click(center)
        }

        assertEquals(emptyList<Long>(), seeks)
        composeRule.onNodeWithText("00:50").assertDoesNotExist()
        composeRule.onNodeWithText("00:10").assertExists()
    }
}
