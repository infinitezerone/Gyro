package dev.gyro.feature.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.data.repository.ScreenshotRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.playback.cast.CastController
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.player.component.CastControlOverlay
import dev.gyro.feature.player.component.CastDevicePickerSheet
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CastPlayerUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val tvDevice = CastDevice(
        id = "uuid:tv-living",
        name = "Living Room TV",
        host = "192.168.1.50",
        locationUrl = "http://192.168.1.50:49152/descr.xml",
        avTransportControlUrl = "http://192.168.1.50:49152/av",
        renderingControlUrl = "http://192.168.1.50:49152/rc",
        modelName = "BRAVIA XR",
    )

    @Test
    fun `PlayerViewModel delegates cast controls to session cast and playback actions to session`() {
        val castSessionFlow = MutableStateFlow<CastSessionState>(
            CastSessionState.Connected(
                device = tvDevice,
                mediaTitle = "Episode 1",
                mediaUri = "https://example.com/1.mp4",
                transportState = CastTransportState.PLAYING,
                positionMs = 15_000L,
                durationMs = 600_000L,
                volume = 30,
            )
        )
        val castController = mockk<CastController>(relaxed = true)
        every { castController.sessionState } returns castSessionFlow
        every { castController.devices } returns MutableStateFlow(listOf(tvDevice))
        every { castController.isScanning } returns MutableStateFlow(false)

        val session = mockk<PlaybackSession>(relaxed = true)
        every { session.cast } returns castController
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.settings } returns flowOf(UserSettings())
        every { settingsRepo.currentSettings } returns UserSettings()

        val vm = PlayerViewModel(
            session = session,
            settingsRepository = settingsRepo,
            thumbnailRepository = mockk(relaxed = true),
            screenshotRepository = mockk(relaxed = true),
            subtitleRepository = mockk(relaxed = true),
            onlineSubtitleRepository = mockk(relaxed = true),
            customFolderRepository = mockk(relaxed = true),
            subtitleFontRepository = mockk<SubtitleFontRepository>(relaxed = true).also {
                every { it.fonts } returns flowOf(emptyList())
            },
            favoritesRepository = mockk<FavoritesRepository>(relaxed = true).also {
                every { it.observeAll() } returns flowOf(emptyList())
            },
        )

        vm.togglePlayPause()
        vm.seekTo(45_000L)
        vm.seekRelative(10_000L)
        vm.setCastVolume(55)
        vm.toggleCastMute()
        vm.startCastDiscovery()
        vm.castToDevice(tvDevice)
        vm.disconnectCast(resumeLocal = true)

        verify(exactly = 1) { session.togglePlayPause() }
        verify(exactly = 1) { session.seekTo(45_000L) }
        verify(exactly = 1) { session.seekRelative(10_000L) }
        verify(exactly = 1) { castController.setVolume(55) }
        verify(exactly = 1) { castController.toggleMute() }
        verify(exactly = 1) { castController.startDiscovery() }
        verify(exactly = 1) { castController.castCurrentMedia(tvDevice) }
        verify(exactly = 1) { castController.disconnect(resumeLocal = true) }

        vm.playNext()
        verify(exactly = 1) { session.navigate(any(), any()) }
    }

    @Test
    fun `CastDevicePickerSheet displays devices and triggers selection and fallback`() {
        var selected: CastDevice? = null
        var openedSystem = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                CastDevicePickerSheet(
                    devices = listOf(tvDevice),
                    isScanning = false,
                    sessionState = CastSessionState.Disconnected,
                    isLandscape = false,
                    onSelectDevice = { selected = it },
                    onRefresh = {},
                    onDisconnect = {},
                    onOpenSystemCastSettings = { openedSystem = true },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Living Room TV").assertIsDisplayed().performClick()
        assertTrue(selected == tvDevice)

        val mirrorTitle = composeRule.activity.getString(R.string.cast_system_mirror_title)
        composeRule.onNodeWithText(mirrorTitle).assertIsDisplayed().performClick()
        assertTrue(openedSystem)
    }

    @Test
    fun `CastControlOverlay displays connected controls and invokes resume phone`() {
        var resumedPhone = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                CastControlOverlay(
                    sessionState = CastSessionState.Connected(
                        device = tvDevice,
                        mediaTitle = "Sample Movie",
                        mediaUri = "file:///movie.mkv",
                        transportState = CastTransportState.PLAYING,
                        positionMs = 60_000L,
                        durationMs = 300_000L,
                        volume = 50,
                        sinkProtocolInfo = listOf(
                            DlnaProtocolInfo("http-get", "*", "image/jpeg", "*"),
                            DlnaProtocolInfo("http-get", "*", "video/mp4", "*"),
                            DlnaProtocolInfo("http-get", "*", "video/x-matroska", "DLNA.ORG_PN=MATROSKA"),
                            DlnaProtocolInfo("http-get", "*", "video/webm", "*"),
                            DlnaProtocolInfo("http-get", "*", "audio/mpeg", "*"),
                            DlnaProtocolInfo("http-get", "*", "audio/flac", "*"),
                            DlnaProtocolInfo("http-get", "*", "video/mp4", "DLNA.ORG_PN=AVC_MP4"),
                        ),
                    ),
                    onTogglePlayPause = {},
                    onSeekRelative = {},
                    onSetVolume = {},
                    onToggleMute = {},
                    onSwitchDevice = {},
                    onRetry = {},
                    onDisconnectResumeLocal = { resumedPhone = true },
                    onDisconnect = {},
                )
            }
        }

        composeRule.onNodeWithText("Sample Movie").assertIsDisplayed()
        composeRule.onNodeWithText("50%").assertIsDisplayed()
        val preview = "video/mp4 / video/x-matroska / video/webm / audio/mpeg"
        val formatsSummary = composeRule.activity.getString(R.string.cast_supported_formats_more, preview, 6)
        val expectedFormats = composeRule.activity.getString(R.string.cast_supported_formats, formatsSummary)
        val detailsTitle = composeRule.activity.getString(R.string.cast_supported_formats_title)
        composeRule.onNodeWithText(expectedFormats).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(detailsTitle).assertIsDisplayed()
        composeRule.onNodeWithText("audio/flac").assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_close)).performClick()
        composeRule.onNodeWithText(detailsTitle).assertDoesNotExist()
        val resumeText = composeRule.activity.getString(R.string.cast_action_resume_phone)
        composeRule.onNodeWithText(resumeText, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(resumeText, useUnmergedTree = true).performClick()
        assertTrue(resumedPhone)
    }

    @Test
    fun `CastControlOverlay hides the format control when no sink formats are reported`() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                CastControlOverlay(
                    sessionState = CastSessionState.Connected(
                        device = tvDevice,
                        mediaTitle = "Sample Movie",
                        mediaUri = "file:///movie.mkv",
                    ),
                    onTogglePlayPause = {},
                    onSeekRelative = {},
                    onSetVolume = {},
                    onToggleMute = {},
                    onSwitchDevice = {},
                    onRetry = {},
                    onDisconnectResumeLocal = {},
                    onDisconnect = {},
                )
            }
        }

        val title = composeRule.activity.getString(R.string.cast_supported_formats_title)
        val emptySummary = composeRule.activity.getString(R.string.cast_supported_formats, "")
        composeRule.onNodeWithText(emptySummary).assertDoesNotExist()
        composeRule.onNodeWithText(title).assertDoesNotExist()
    }
}
