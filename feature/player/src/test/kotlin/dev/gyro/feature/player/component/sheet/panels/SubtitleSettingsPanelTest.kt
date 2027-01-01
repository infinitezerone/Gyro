package dev.gyro.feature.player.component.sheet.panels

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.PlayerSubtitleSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SubtitleSettingsPanelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun primaryAndSecondarySubtitleSelection_dispatchesExpectedIds() {
        var selectedTrack: Pair<TrackType, Int>? = null
        var selectedSecondaryId: Int? = null
        val tracks = listOf(
            TrackInfo(
                id = 1,
                type = TrackType.SUBTITLE,
                title = "Chinese (ASS)",
                lang = "chi",
                isSelected = true,
                subtitleKind = SubtitleTrackKind.TEXT_STYLED,
            ),
            TrackInfo(
                id = 2,
                type = TrackType.SUBTITLE,
                title = "English (SRT)",
                lang = "eng",
                isSelected = false,
                subtitleKind = SubtitleTrackKind.TEXT_PLAIN,
            ),
        )

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(tracks = tracks),
                    callbacks = PlayerSheetCallbacks(
                        onSelectTrack = { type, id -> selectedTrack = type to id },
                        onSelectSecondarySubtitle = { selectedSecondaryId = it },
                    ),
                )
            }
        }

        val disableLabel = composeRule.activity.getString(R.string.track_none_subtitle)
        composeRule.onNodeWithText(disableLabel).performClick()
        assertEquals(TrackType.SUBTITLE to 0, selectedTrack)

        composeRule.onAllNodesWithText("English (SRT)").onFirst().performClick()
        assertEquals(TrackType.SUBTITLE to 2, selectedTrack)

        val secondaryRowLabel = composeRule.activity.getString(R.string.track_secondary_subtitle)
        composeRule.onNodeWithText(secondaryRowLabel).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onAllNodesWithText("English (SRT)").onLast().performClick()
        assertEquals(2, selectedSecondaryId)

        composeRule.onNodeWithText(secondaryRowLabel).performScrollTo().performClick()
        val secondaryNone = composeRule.activity.getString(R.string.track_secondary_none)
        composeRule.onNode(
            hasText(secondaryNone) and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton),
        ).assertIsDisplayed().performClick()
        assertEquals(0, selectedSecondaryId)
    }

    @Test
    fun fontsAndEncodingCard_offersFontSelectionInsteadOfGrid() {
        var pickedFamily: String? = null
        val tracks = listOf(
            TrackInfo(
                id = 1,
                type = TrackType.SUBTITLE,
                title = "English (SRT)",
                lang = "eng",
                isSelected = true,
                subtitleKind = SubtitleTrackKind.TEXT_PLAIN,
            ),
        )
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        tracks = tracks,
                        subtitleFonts = listOf(
                            dev.gyro.core.model.SubtitleFont("Arial.ttf", 1024L, null, "Arial"),
                        ),
                        subtitleFontFamily = "Arial",
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onSetSubtitleFontFamily = { pickedFamily = it },
                    ),
                )
            }
        }

        val sectionTitle = composeRule.activity.getString(R.string.sheet_section_sub_fonts_encoding)
        composeRule.onNodeWithText(sectionTitle).performScrollTo().assertIsDisplayed()

        val fontRowTitle = composeRule.activity.getString(R.string.sub_font_family_title)
        composeRule.onNodeWithText(fontRowTitle).performScrollTo().assertIsDisplayed()

        val importTitle = composeRule.activity.getString(R.string.sub_fonts_import_action)
        composeRule.onNodeWithText(importTitle).performScrollTo().assertIsDisplayed()

        // Expand the font sheet and switch to 'Follow subtitle'; confirm the selection is sent back.
        composeRule.onNodeWithText(fontRowTitle).performScrollTo().performClick()
        val followSubtitle = composeRule.activity.getString(R.string.sub_font_family_default)
        composeRule.onNodeWithText(followSubtitle).performClick()

        assertEquals("", pickedFamily)
    }

    @Test
    fun noSelectedTrack_hidesDelayStyleAndFontsSections() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sync_sub_delay)).assertDoesNotExist()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sheet_section_sub_style)).assertDoesNotExist()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.sheet_section_sub_fonts_encoding)).assertDoesNotExist()
    }

    @Test
    fun folderGrantAction_visibilityFollowsCoverageState() {
        var isCovered by mutableStateOf(false)
        var grantClicked = false

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(isSubtitleFolderCovered = isCovered),
                    callbacks = PlayerSheetCallbacks(
                        onGrantSubtitleFolder = { grantClicked = true },
                    ),
                )
            }
        }

        val grantLabel = composeRule.activity.getString(R.string.subtitle_auto_match_grant_title)
        composeRule.onNodeWithText(grantLabel).performScrollTo().assertIsDisplayed().performClick()
        assertTrue(grantClicked)

        composeRule.runOnIdle { isCovered = true }
        composeRule.onNodeWithText(grantLabel).assertDoesNotExist()
    }

    @Test
    fun aiSubtitleEntryRow_opensAiPanelAndShowsCompactProgressWhenTranslating() {
        var openedAiPanel = false
        var cancelledTranslation = false
        var translationState by mutableStateOf<TextSubtitleTranslationState>(TextSubtitleTranslationState.Idle)

        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        aiSubtitlesAvailable = true,
                        aiSubtitleConfigured = false,
                        aiSubtitleEnabled = false,
                        textTranslationState = translationState,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onOpenAiSubtitlePanel = { openedAiPanel = true },
                        onCancelTextSubtitleTranslation = { cancelledTranslation = true },
                    ),
                )
            }
        }

        val entryTitle = composeRule.activity.getString(R.string.ai_subtitle_panel_title)
        composeRule.onNodeWithText(entryTitle).performScrollTo().assertIsDisplayed().performClick()
        assertTrue(openedAiPanel)

        composeRule.runOnIdle {
            translationState = TextSubtitleTranslationState.Translating(
                completedCues = 12,
                totalCues = 100,
                trackTitle = "English",
                targetLanguage = "简体中文",
            )
        }
        val compactProgress = composeRule.activity.getString(R.string.ai_subtitle_translate_compact_progress, 12, 100)
        composeRule.onNodeWithText(compactProgress).performScrollTo().assertIsDisplayed()
        val cancelLabel = composeRule.activity.getString(R.string.ai_subtitle_translate_cancel)
        composeRule.onNodeWithText(cancelLabel).performClick()
        assertTrue(cancelledTranslation)
    }

    @Test
    fun aiSubtitlePanel_unconfiguredLiveAsr_routesToAiSettingsAndNoTrackShowsHint() {
        var openedAiSettings = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AiSubtitlePanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        aiSubtitlesAvailable = true,
                        aiSubtitleConfigured = false,
                        aiSubtitleEnabled = false,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onOpenAiSubtitleSettings = { openedAiSettings = true },
                    ),
                )
            }
        }

        val noTrackHint = composeRule.activity.getString(R.string.ai_subtitle_translate_no_track)
        composeRule.onNodeWithText(noTrackHint).assertIsDisplayed()

        val setupLabel = composeRule.activity.getString(R.string.ai_subtitle_action_setup_now)
        composeRule.onNodeWithText(setupLabel).performScrollTo().assertIsDisplayed().performClick()
        assertTrue(openedAiSettings)
    }

    @Test
    fun aiSubtitlePanel_textSubtitleTrack_triggersTranslateCallback() {
        var translateClicked = false
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AiSubtitlePanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        tracks = listOf(
                            TrackInfo(
                                id = 1,
                                type = TrackType.SUBTITLE,
                                title = "English",
                                lang = "eng",
                                isSelected = true,
                                codec = "subrip",
                            ),
                        ),
                        aiSubtitlesAvailable = true,
                        aiTextTranslationConfigured = true,
                        aiTargetLanguage = "zh-CN",
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onTranslateCurrentSubtitleTrack = { translateClicked = true },
                    ),
                )
            }
        }

        val translateLabel = composeRule.activity.getString(
            R.string.ai_subtitle_translate_track_title,
            "简体中文",
        )
        composeRule.onNodeWithText(translateLabel).performScrollTo().assertIsDisplayed().performClick()
        assertTrue(translateClicked)
    }

    @Test
    fun aiSubtitlePanel_bitmapSubtitleTrack_showsUnsupportedMessageInsteadOfTranslateAction() {
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                AiSubtitlePanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        tracks = listOf(
                            TrackInfo(
                                id = 1,
                                type = TrackType.SUBTITLE,
                                title = "PGS",
                                lang = "eng",
                                isSelected = true,
                                codec = "hdmv_pgs_subtitle",
                            ),
                        ),
                        aiSubtitlesAvailable = true,
                        aiTextTranslationConfigured = true,
                        aiTargetLanguage = "zh-CN",
                    ),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }

        val unsupportedLabel = composeRule.activity.getString(R.string.ai_subtitle_translate_bitmap_unsupported)
        composeRule.onNodeWithText(unsupportedLabel).performScrollTo().assertIsDisplayed()
        val translateLabel = composeRule.activity.getString(
            R.string.ai_subtitle_translate_track_title,
            "简体中文",
        )
        composeRule.onNodeWithText(translateLabel).assertDoesNotExist()
    }

    @Test
    fun exportEmbeddedSubtitle_visibleOnlyForLocalEmbeddedTextTrack() {
        var exportedPreferAss: Boolean? = null
        val embeddedAssTrack = TrackInfo(
            id = 1,
            type = TrackType.SUBTITLE,
            title = "Chinese (ASS)",
            lang = "chi",
            isSelected = true,
            isExternal = false,
            subtitleKind = SubtitleTrackKind.TEXT_STYLED,
        )
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        tracks = listOf(embeddedAssTrack),
                        isLocalMedia = true,
                    ),
                    callbacks = PlayerSheetCallbacks(
                        onExportEmbeddedSubtitle = { exportedPreferAss = it },
                    ),
                )
            }
        }

        val exportLabel = composeRule.activity.getString(R.string.sub_export_embedded)
        composeRule.onNodeWithText(exportLabel).performScrollTo().assertIsDisplayed().performClick()
        val assFormatLabel = composeRule.activity.getString(R.string.sub_export_format_ass)
        composeRule.onNodeWithText(assFormatLabel).assertIsDisplayed().performClick()
        assertEquals(true, exportedPreferAss)
    }

    @Test
    fun exportEmbeddedSubtitle_hiddenForExternalAndBitmapTracks() {
        val externalTrack = TrackInfo(
            id = 1,
            type = TrackType.SUBTITLE,
            title = "External.srt",
            lang = "en",
            isSelected = true,
            isExternal = true,
            subtitleKind = SubtitleTrackKind.TEXT_PLAIN,
        )
        composeRule.setContent {
            GyroTheme(darkTheme = true, monochrome = true) {
                SubtitleSettingsPanelContent(
                    state = PlayerSubtitleSettingsPanelUiState(
                        tracks = listOf(externalTrack),
                        isLocalMedia = true,
                    ),
                    callbacks = PlayerSheetCallbacks(),
                )
            }
        }
        val exportLabel = composeRule.activity.getString(R.string.sub_export_embedded)
        composeRule.onNodeWithText(exportLabel).assertDoesNotExist()
    }
}
