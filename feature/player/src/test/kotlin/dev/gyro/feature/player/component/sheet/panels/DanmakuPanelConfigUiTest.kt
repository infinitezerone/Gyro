package dev.gyro.feature.player.component.sheet.panels

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.feature.player.PlayerDanmakuPanelUiState
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DanmakuPanelConfigUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun unconfiguredServiceOffersLocalXmlAndServiceSetupInsteadOfOnlineSearch() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                DanmakuPanelContent(
                    state = PlayerDanmakuPanelUiState(danmakuEnabled = true),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        val configure = composeRule.activity.getString(R.string.danmaku_configure_service)
        val unconfigured = composeRule.activity.getString(R.string.danmaku_status_unconfigured)
        val searchOnline = composeRule.activity.getString(R.string.danmaku_search_online)
        composeRule.onNodeWithText(configure).assertIsDisplayed()
        composeRule.onNodeWithText(unconfigured).assertIsDisplayed()
        composeRule.onNodeWithText(searchOnline).assertDoesNotExist()
        val importXml = composeRule.activity.getString(R.string.danmaku_import_xml)
        composeRule.onNodeWithText(importXml).assertIsDisplayed()
    }

    @Test
    fun configuredServiceOffersOnlineSearch() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                DanmakuPanelContent(
                    state = PlayerDanmakuPanelUiState(
                        danmakuEnabled = true,
                        danmakuConfig = DanmakuConfig(endpoint = "https://danmaku.example.com"),
                    ),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        val searchOnline = composeRule.activity.getString(R.string.danmaku_search_online)
        val serviceTitle = composeRule.activity.getString(R.string.danmaku_service_title)
        val searchHint = composeRule.activity.getString(R.string.danmaku_search_hint)
        val configure = composeRule.activity.getString(R.string.danmaku_configure_service)
        composeRule.onNodeWithText(searchOnline).assertIsDisplayed()
        composeRule.onNodeWithText(serviceTitle).assertDoesNotExist()
        composeRule.onNodeWithText(searchHint).assertDoesNotExist()
        composeRule.onNodeWithText(configure).assertDoesNotExist()
    }
}
