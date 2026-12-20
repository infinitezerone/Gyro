package dev.gyro.feature.remote

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.RemoteSourceType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ProtocolDropdownSelectorTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun selectingTypeFromDropdownUpdatesValueAndDescription() {
        var selected by mutableStateOf(RemoteSourceType.SMB)
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                ProtocolDropdownSelector(
                    selectedType = selected,
                    onSelectType = { selected = it },
                )
            }
        }

        val selectorLabel = composeRule.activity.getString(R.string.remote_type_selector_label)
        val smbDescription = composeRule.activity.getString(R.string.remote_type_smb_desc)
        val webDavDescription = composeRule.activity.getString(R.string.remote_type_webdav_desc)
        composeRule.onNodeWithText(selectorLabel).assertIsDisplayed()
        composeRule.onNodeWithText("SMB").assertIsDisplayed()
        composeRule.onNodeWithText(smbDescription).assertIsDisplayed()

        composeRule.onNodeWithText(selectorLabel).performClick()
        composeRule.onNodeWithText("WebDAV").assertIsDisplayed().performClick()

        composeRule.runOnIdle { assertEquals(RemoteSourceType.WEBDAV, selected) }
        composeRule.onNodeWithText("WebDAV").assertIsDisplayed()
        composeRule.onNodeWithText(webDavDescription).assertIsDisplayed()
    }
}
