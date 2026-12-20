package dev.gyro.feature.settings.backup

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackupRestoreUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun emptyBackupScreen_explainsScopeAndOpensWebDavServerEditor() {
        var addRequests = 0
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                BackupRestoreContent(
                    uiState = BackupRestoreUiState(),
                    onBack = {},
                    onAddWebDavSource = { addRequests++ },
                    onIncludeFontsChanged = {},
                    onExportPassphraseChanged = {},
                    onExportFile = {},
                    onImportFile = {},
                    onSelectWebDavSource = {},
                    onWebDavDirectoryChanged = {},
                    onUploadWebDav = {},
                    onRefreshWebDav = {},
                    onInspectWebDavEntry = {},
                    onRestorePassphraseChanged = {},
                    onConfirmRestore = {},
                    onDismissRestore = {},
                )
            }
        }

        val overview = composeRule.activity.getString(R.string.backup_overview_title)
        composeRule.onNodeWithText(overview).assertIsDisplayed()

        val webDavHeader = composeRule.activity.getString(R.string.backup_section_webdav)
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText(webDavHeader))
        val addServer = composeRule.activity.getString(R.string.backup_webdav_add_source)
        composeRule.onNodeWithText(addServer).assertIsDisplayed().performClick()
        assertEquals(1, addRequests)
    }

    @Test
    fun existingWebDavSource_keepsAddServerShortcutAvailable() {
        var addRequests = 0
        val source = RemoteSource(
            id = "dav-1",
            type = RemoteSourceType.WEBDAV,
            name = "Home NAS",
            host = "nas.local",
            port = 5006,
            params = RemoteSourceParams.WebDav(),
        )
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                BackupRestoreContent(
                    uiState = BackupRestoreUiState(
                        webDavSources = listOf(source),
                        selectedWebDavSourceId = source.id,
                        webDavDirectory = "GyroBackups",
                    ),
                    onBack = {},
                    onAddWebDavSource = { addRequests++ },
                    onIncludeFontsChanged = {},
                    onExportPassphraseChanged = {},
                    onExportFile = {},
                    onImportFile = {},
                    onSelectWebDavSource = {},
                    onWebDavDirectoryChanged = {},
                    onUploadWebDav = {},
                    onRefreshWebDav = {},
                    onInspectWebDavEntry = {},
                    onRestorePassphraseChanged = {},
                    onConfirmRestore = {},
                    onDismissRestore = {},
                )
            }
        }

        val webDavHeader = composeRule.activity.getString(R.string.backup_section_webdav)
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText(webDavHeader))
        val addServer = composeRule.activity.getString(R.string.backup_webdav_add_short)
        composeRule.onNodeWithText(addServer).assertIsDisplayed().performClick()
        assertEquals(1, addRequests)
    }
}
