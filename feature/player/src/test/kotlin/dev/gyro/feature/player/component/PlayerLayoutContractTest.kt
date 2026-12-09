package dev.gyro.feature.player.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerWindowLayout
import dev.gyro.feature.player.gesture.rememberGestureHudState
import dev.gyro.feature.player.gesture.GestureHudState
import dev.gyro.feature.player.gesture.computeControlsGestureGuardMetrics
import dev.gyro.feature.player.gesture.isInControlsBrightnessVolumeGuardZone
import dev.gyro.feature.player.rememberPlayerWindowLayout
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/**
 * Multi-form-factor layout & gesture guard contract tests across Phone Portrait, Phone Landscape,
 * and Large Screen / Foldable viewports rendered through real Compose measure/layout passes.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PlayerLayoutContractTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val noOpActions = PlayerOverlayActions(
        onTogglePlayPause = {},
        onToggleLock = {},
        onSeekToFraction = {},
        onEnterPiP = {},
        onOpenSheetTab = {},
        onToggleOrientation = {},
        onBack = {},
    )

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun phonePortrait_controlsStayNonOverlappingInBoundsAndCoveredByGestureGuard() {
        var resolvedLayout: PlayerWindowLayout? = null
        setPlayerOverlaysContent(
            hudState = GestureHudState.Volume(volumeRatio = 0.5f, percent = 50),
            onLayoutResolved = { resolvedLayout = it },
        )

        val rootBounds = composeRule.onNodeWithTag("player_overlay_root").fetchSemanticsNode().boundsInRoot
        val topBar = composeRule.onNodeWithTag("player_top_bar").fetchSemanticsNode().boundsInRoot
        val bottomBar = composeRule.onNodeWithTag("player_bottom_bar").fetchSemanticsNode().boundsInRoot
        val hudPill = composeRule.onNodeWithTag("player_hud_level_pill").fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithContentDescription(str(R.string.cd_enter_fullscreen)).assertIsDisplayed()
        val backNode = composeRule.onNodeWithContentDescription(str(R.string.action_back)).fetchSemanticsNode()
        val moreNode = composeRule.onNodeWithContentDescription(str(R.string.cd_settings)).fetchSemanticsNode()
        val lockNode = composeRule.onNodeWithContentDescription(str(R.string.cd_lock)).fetchSemanticsNode()
        val shotNode = composeRule.onNodeWithContentDescription(str(R.string.cd_screenshot)).fetchSemanticsNode()

        val layout = resolvedLayout!!
        assertTrue("Expected portrait compact layout", !layout.isLandscape && !layout.isLargeScreen)
        assertWithinViewport(topBar, rootBounds, "portrait topBar")
        assertWithinViewport(bottomBar, rootBounds, "portrait bottomBar")
        assertWithinViewport(hudPill, rootBounds, "portrait hudPill")
        assertTrue("topBar (${topBar.bottom}) must stay above bottomBar (${bottomBar.top})", topBar.bottom <= bottomBar.top)
        assertTrue("hudPill (${hudPill.bottom}) must stay above bottomBar (${bottomBar.top})", hudPill.bottom <= bottomBar.top)

        val guard = computeControlsGestureGuardMetrics(
            density = composeRule.density.density,
            statusBarTopPx = 0,
            cutoutTopPx = 0,
            cutoutLeftPx = 0,
            cutoutRightPx = 0,
            navBarBottomPx = 0,
            landscapeHorizontalInsetDp = layout.landscapeHorizontalInset.value,
            isLandscapeLayout = layout.isLandscape,
        )
        val containerSize = IntSize(rootBounds.width.roundToInt(), rootBounds.height.roundToInt())
        listOf(backNode, moreNode, lockNode, shotNode).forEach { node ->
            assertTrue(
                "Rendered control ${node.boundsInRoot} center must fall inside ControlsGestureGuard",
                isInControlsBrightnessVolumeGuardZone(
                    downPosition = node.boundsInRoot.center,
                    containerSize = containerSize,
                    controlsVisible = true,
                    metrics = guard,
                ),
            )
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun phoneLandscape_controlsKeepSideInsetsAndSeparateTopMiddleBottomBands() {
        var resolvedLayout: PlayerWindowLayout? = null
        setPlayerOverlaysContent(
            hudState = GestureHudState.Brightness(brightnessRatio = 0.7f, percent = 70),
            onLayoutResolved = { resolvedLayout = it },
        )

        val rootBounds = composeRule.onNodeWithTag("player_overlay_root").fetchSemanticsNode().boundsInRoot
        val topBar = composeRule.onNodeWithTag("player_top_bar").fetchSemanticsNode().boundsInRoot
        val bottomBar = composeRule.onNodeWithTag("player_bottom_bar").fetchSemanticsNode().boundsInRoot
        val hudPill = composeRule.onNodeWithTag("player_hud_level_pill").fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithContentDescription(str(R.string.cd_exit_fullscreen)).assertIsDisplayed()
        val backNode = composeRule.onNodeWithContentDescription(str(R.string.action_back)).fetchSemanticsNode()
        val moreNode = composeRule.onNodeWithContentDescription(str(R.string.cd_settings)).fetchSemanticsNode()
        val lockNode = composeRule.onNodeWithContentDescription(str(R.string.cd_lock)).fetchSemanticsNode()
        val shotNode = composeRule.onNodeWithContentDescription(str(R.string.cd_screenshot)).fetchSemanticsNode()

        val layout = resolvedLayout!!
        assertTrue("Expected landscape phone layout", layout.isLandscape && !layout.isLargeScreen)
        assertWithinViewport(topBar, rootBounds, "landscape topBar")
        assertWithinViewport(bottomBar, rootBounds, "landscape bottomBar")
        assertWithinViewport(hudPill, rootBounds, "landscape hudPill")

        assertTrue("topBar must stay above lock button", topBar.bottom <= lockNode.boundsInRoot.top)
        assertTrue("lock button must stay above bottomBar", lockNode.boundsInRoot.bottom <= bottomBar.top)
        assertTrue("topBar must stay above screenshot button", topBar.bottom <= shotNode.boundsInRoot.top)
        assertTrue("screenshot button must stay above bottomBar", shotNode.boundsInRoot.bottom <= bottomBar.top)

        val minInsetPx = with(composeRule.density) { LandscapeMinSideInset.toPx() }
        assertTrue("lock button should respect horizontal inset ($minInsetPx)", lockNode.boundsInRoot.left >= minInsetPx)
        assertTrue("shot button should respect horizontal inset ($minInsetPx)", shotNode.boundsInRoot.right <= rootBounds.width - minInsetPx)

        val guard = computeControlsGestureGuardMetrics(
            density = composeRule.density.density,
            statusBarTopPx = 0,
            cutoutTopPx = 0,
            cutoutLeftPx = 0,
            cutoutRightPx = 0,
            navBarBottomPx = 0,
            landscapeHorizontalInsetDp = layout.landscapeHorizontalInset.value,
            isLandscapeLayout = layout.isLandscape,
        )
        val containerSize = IntSize(rootBounds.width.roundToInt(), rootBounds.height.roundToInt())
        listOf(backNode, moreNode, lockNode, shotNode).forEach { node ->
            assertTrue(
                "Rendered landscape control ${node.boundsInRoot} center must fall inside ControlsGestureGuard",
                isInControlsBrightnessVolumeGuardZone(
                    downPosition = node.boundsInRoot.center,
                    containerSize = containerSize,
                    controlsVisible = true,
                    metrics = guard,
                ),
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-port")
    fun largeScreen_hidesOrientationToggleAndKeepsBarsBounded() {
        var resolvedLayout: PlayerWindowLayout? = null
        setPlayerOverlaysContent(
            hudState = GestureHudState.Volume(volumeRatio = 0.4f, percent = 40),
            onLayoutResolved = { resolvedLayout = it },
        )

        val layout = resolvedLayout!!
        assertTrue("Expected large screen expanded layout", layout.isLargeScreen && layout.isLandscape)
        composeRule.onNodeWithContentDescription(str(R.string.cd_enter_fullscreen)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(str(R.string.cd_exit_fullscreen)).assertDoesNotExist()

        val rootBounds = composeRule.onNodeWithTag("player_overlay_root").fetchSemanticsNode().boundsInRoot
        val topBar = composeRule.onNodeWithTag("player_top_bar").fetchSemanticsNode().boundsInRoot
        val bottomBar = composeRule.onNodeWithTag("player_bottom_bar").fetchSemanticsNode().boundsInRoot
        val hudPill = composeRule.onNodeWithTag("player_hud_level_pill").fetchSemanticsNode().boundsInRoot

        assertWithinViewport(topBar, rootBounds, "large topBar")
        assertWithinViewport(bottomBar, rootBounds, "large bottomBar")
        assertWithinViewport(hudPill, rootBounds, "large hudPill")
        assertTrue("topBar (${topBar.bottom}) must stay above bottomBar (${bottomBar.top})", topBar.bottom <= bottomBar.top)
        assertTrue("hudPill (${hudPill.bottom}) must stay above bottomBar (${bottomBar.top})", hudPill.bottom <= bottomBar.top)
    }

    private fun setPlayerOverlaysContent(
        hudState: GestureHudState,
        onLayoutResolved: (PlayerWindowLayout) -> Unit,
    ) {
        composeRule.setContent {
            val layout = rememberPlayerWindowLayout()
            onLayoutResolved(layout)
            GyroTheme(darkTheme = true, monochrome = true) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("player_overlay_root"),
                ) {
                    PlayerControlsOverlay(
                        isVisible = true,
                        isLocked = false,
                        title = "Sample Episode.mkv",
                        isPlaying = true,
                        timePosMs = { 60_000L },
                        durationMs = { 120_000L },
                        bufferedPosMs = { 90_000L },
                        resizeMode = ResizeMode.FIT,
                        speed = 1.0f,
                        scrubState = PlayerScrubState(),
                        actions = noOpActions,
                        windowLayout = layout,
                    )
                    PlayerHudOverlay(
                        hud = rememberGestureHudState(hudState),
                        scrubState = PlayerScrubState(),
                        durationMs = { 120_000L },
                        windowLayout = layout,
                        clock = GyroClock.System,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun str(resId: Int): String = composeRule.activity.getString(resId)

    private fun assertWithinViewport(bounds: Rect, viewport: Rect, name: String) {
        assertTrue("$name left (${bounds.left}) < 0", bounds.left >= -0.5f)
        assertTrue("$name top (${bounds.top}) < 0", bounds.top >= -0.5f)
        assertTrue("$name right (${bounds.right}) > ${viewport.right}", bounds.right <= viewport.right + 0.5f)
        assertTrue("$name bottom (${bounds.bottom}) > ${viewport.bottom}", bounds.bottom <= viewport.bottom + 0.5f)
        assertTrue("$name width <= 0", bounds.width > 0f)
        assertTrue("$name height <= 0", bounds.height > 0f)
    }
}
