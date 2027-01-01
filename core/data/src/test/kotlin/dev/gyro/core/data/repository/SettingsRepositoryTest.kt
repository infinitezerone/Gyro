package dev.gyro.core.data.repository

import androidx.datastore.core.DataStore
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HWDEC_HARDWARE
import dev.gyro.core.model.HWDEC_SOFTWARE
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Behaviour of the DataStore-backed settings repository.
 *
 * These run against a real file-backed DataStore on a real IO dispatcher instead of a
 * SharedPreferences fake: the initial load, the write path and the serializer are exactly the
 * parts a fake would paper over.
 */
class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun newStore(scope: CoroutineScope, name: String): DataStore<UserSettings> =
        UserSettingsDataStoreFactory.createForFile(File(tempFolder.root, "$name.json"), scope)

    private fun newRepo(store: DataStore<UserSettings>, scope: CoroutineScope): SettingsRepository =
        DefaultSettingsRepository(store)

    /** The repository loads asynchronously; every read of persisted state has to wait for it. */
    private suspend fun SettingsRepository.awaitSettings(
        predicate: (UserSettings) -> Boolean,
    ): UserSettings = withTimeout(3_000) { settings.first(predicate) }

    @Test
    fun defaultsWhenStoreIsEmpty() = runBlocking {
        val scope = newScope()
        try {
            val repo = newRepo(newStore(scope, "defaults"), scope)

            val current = repo.settings.first()

            assertTrue(current.autoResume)
            assertFalse(current.backgroundAudio)
            assertEquals(10, current.seekStepSeconds)
            assertEquals(HWDEC_HARDWARE, current.defaultHwdec)
            assertTrue(current.subAutoLoad)
            assertTrue(current.gesturesEnabled)

            val gesture = current.gestureConfig
            assertFalse(gesture.isLocked)
            assertTrue(gesture.isVolumeEnabled)
            assertTrue(gesture.isBrightnessEnabled)
            assertTrue(gesture.isSeekEnabled)
            assertTrue(gesture.isZoomEnabled)
            assertFalse(gesture.swapVolumeAndBrightness)
            assertEquals(10, gesture.doubleTapSeekSeconds)
            assertEquals(2.0f, gesture.longPressSpeed, 0.001f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun persistedSettingsAreLoadedOnCreation() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "persisted")
            val persisted = UserSettings(
                autoResume = false,
                backgroundAudio = true,
                seekStepSeconds = 30,
                defaultHwdec = HWDEC_SOFTWARE,
                subAutoLoad = false,
                gesturesEnabled = false,
            )
            store.updateData { persisted }

            val repo = newRepo(store, scope)
            val current = repo.awaitSettings { it == persisted }

            assertEquals(persisted, repo.currentSettings)
            assertFalse(current.autoResume)
            assertTrue(current.backgroundAudio)
            assertEquals(30, current.seekStepSeconds)
            assertEquals(HWDEC_SOFTWARE, current.defaultHwdec)
            assertFalse(current.subAutoLoad)
            assertFalse(current.gesturesEnabled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updatesSurviveRepositoryRecreation() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "recreate")
            val first = newRepo(store, scope)
            first.setAutoResume(false)
            first.setSeekStepSeconds(25)

            // A second instance over the same store: this is what a configuration change or a
            // ViewModel recreation looks like, and it must not resurrect the defaults.
            val second = newRepo(store, scope)
            val restored = second.awaitSettings { it.seekStepSeconds == 25 }

            assertFalse(restored.autoResume)
            assertEquals(25, restored.seekStepSeconds)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun gestureConfigRoundTripsThroughDisk() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "gestures")
            val custom = PlayerGestureConfig(
                isLocked = true,
                isVolumeEnabled = false,
                isBrightnessEnabled = false,
                isSeekEnabled = false,
                isZoomEnabled = false,
                isDoubleTapSeekEnabled = false,
                isDoubleTapPlayPauseEnabled = false,
                isLongPressSpeedEnabled = false,
                swapVolumeAndBrightness = true,
                doubleTapSeekSeconds = 25,
                longPressSpeed = 3.5f,
                edgeExclusionPx = 120f,
                volumeSensitivity = 1.8f,
                brightnessSensitivity = 0.6f,
                longPressTimeoutMs = 600L,
                doubleTapTimeoutMs = 400L,
                singleTapDelayMs = 350L,
            )
            newRepo(store, scope).setGestureConfig(custom)

            val restored = newRepo(store, scope).awaitSettings { it.gestureConfig == custom }

            assertEquals(custom, restored.gestureConfig)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun setSeekStepSecondsKeepsGestureDoubleTapInSync() = runBlocking {
        val scope = newScope()
        try {
            val repo = newRepo(newStore(scope, "seek_sync"), scope)

            repo.setSeekStepSeconds(15)

            val settled = repo.awaitSettings { it.seekStepSeconds == 15 }
            assertEquals(15, settled.seekStepSeconds)
            assertEquals(15, settled.gestureConfig.doubleTapSeekSeconds)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resetGestureConfigRestoresDefaults() = runBlocking {
        val scope = newScope()
        try {
            val repo = newRepo(newStore(scope, "reset"), scope)
            repo.updateGestureConfig { it.copy(isLocked = true, longPressSpeed = 3f) }
            repo.resetGestureConfigToDefault()

            val gesture = repo.awaitSettings { it.gestureConfig == PlayerGestureConfig() }.gestureConfig
            assertFalse(gesture.isLocked)
            assertEquals(2.0f, gesture.longPressSpeed, 0.001f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun blankHwdecIsStoredVerbatim() = runBlocking {
        val scope = newScope()
        try {
            val repo = newRepo(newStore(scope, "hwdec"), scope)

            repo.setDefaultHwdec("")

            assertEquals("", repo.awaitSettings { it.defaultHwdec == "" }.defaultHwdec)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun settingsFlowReflectsUpdatesImmediately() = runBlocking {
        val scope = newScope()
        try {
            val repo = newRepo(newStore(scope, "flow"), scope)
            val before = repo.settings.first()

            val returned = repo.setBackgroundAudio(true)

            assertTrue(returned.backgroundAudio)
            val settled = repo.awaitSettings { it.backgroundAudio }
            assertEquals(before.copy(backgroundAudio = true), settled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun audioAndSubtitlePreferencesRoundTripAndClamp() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "audio_sub")
            val repo = newRepo(store, scope)

            repo.setAudioPassthrough(true)
            repo.setPreferredAudioLanguages("  zh,chi  ")
            repo.setPreferredSubtitleLanguages("en,eng")
            repo.setSubtitleScale(9.0)
            repo.setSubtitlePositionPercent(120L)
            repo.setSubAssOverride(SubAssOverrideMode.FORCE)
            repo.setSubtitleCodepage("  gb18030  ")
            repo.setSubtitleColor(" #FFFFE066 ")
            repo.setSubtitleBorderSize(9.5)
            repo.setSubtitleBackColor(" #80000000 ")
            repo.setSkipIntroSeconds(999)
            repo.setSkipOutroSeconds(-10)
            repo.setAutoSkipIntroOutro(true)

            val restored = newRepo(store, scope).awaitSettings {
                it.subAssOverrideLevel == SubAssOverrideMode.FORCE &&
                    it.subtitleCodepage == "gb18030" && it.autoSkipIntroOutro
            }
            assertTrue(restored.audioPassthrough)
            assertEquals("zh,chi", restored.preferredAudioLanguages)
            assertEquals("en,eng", restored.preferredSubtitleLanguages)
            assertEquals(3.0, restored.subtitleScale, 0.001)
            assertEquals(100L, restored.subtitlePositionPercent)
            assertEquals(SubAssOverrideMode.FORCE, restored.subAssOverrideLevel)
            assertEquals("gb18030", restored.subtitleCodepage)
            assertEquals("#FFFFE066", restored.subtitleColor)
            assertEquals(6.0, restored.subtitleBorderSize, 0.001)
            assertEquals("#80000000", restored.subtitleBackColor)
            assertEquals(300, restored.skipIntroSeconds)
            assertEquals(0, restored.skipOutroSeconds)
            assertTrue(restored.autoSkipIntroOutro)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun stylePresetsSaveApplyDeleteRoundTrip() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "style_presets")
            val repo = newRepo(store, scope)

            // Save: names are trimmed; saving the same id again overwrites instead of appending.
            val preset = SubtitleStylePreset(
                id = "p1",
                name = "  我的风格  ",
                scale = 1.4,
                positionPercent = 90L,
                colorHex = "#FFFFE066",
                borderSize = 3.0,
                backColorHex = "#80000000",
            )
            repo.saveSubtitleStylePreset(preset)
            repo.saveSubtitleStylePreset(preset.copy(name = "我的风格", backColorHex = "#FF000000"))

            // Apply: out-of-range values clamp exactly like the manual setters; an empty color does not overwrite the current value.
            repo.setSubtitleColor("#FFFFFFFF")
            repo.applySubtitleStylePreset(
                SubtitleStylePreset(
                    id = "wild",
                    name = "越界",
                    scale = 9.0,
                    positionPercent = 120L,
                    colorHex = "  ",
                    borderSize = -1.0,
                    backColorHex = "#80000000",
                ),
            )
            assertEquals(3.0, store.data.first().subtitleScale, 0.001)
            assertEquals(100L, store.data.first().subtitlePositionPercent)
            assertEquals(0.0, store.data.first().subtitleBorderSize, 0.001)
            assertEquals("#FFFFFFFF", store.data.first().subtitleColor)

            // The list is empty after deletion.
            repo.deleteSubtitleStylePreset("p1")
            assertTrue(store.data.first().subtitleStylePresets.isEmpty())

            // Backfill and rebuild the repository: the preset list must survive a serialization round-trip unchanged
            // (a dropped key or changed type triggers a CorruptionHandler full reset).
            repo.saveSubtitleStylePreset(preset.copy(name = "我的风格", backColorHex = "#FF000000"))
            val restored = newRepo(store, scope).awaitSettings { it.subtitleStylePresets.size == 1 }
            val saved = restored.subtitleStylePresets.single()
            assertEquals("p1", saved.id)
            assertEquals("我的风格", saved.name)
            assertEquals(1.4, saved.scale, 0.001)
            assertEquals(90L, saved.positionPercent)
            assertEquals("#FFFFE066", saved.colorHex)
            assertEquals(3.0, saved.borderSize, 0.001)
            assertEquals("#FF000000", saved.backColorHex)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun debandStrengthAndMiscSettingsRoundTrip() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "deband_misc")
            val repo = newRepo(store, scope)

            repo.setDebandStrength(DebandStrength.LOW)
            var current = store.data.first()
            assertEquals("low", current.debandStrength)
            assertTrue(current.deband)

            repo.setDebandStrength(DebandStrength.OFF)
            current = store.data.first()
            assertEquals("off", current.debandStrength)
            assertFalse(current.deband)
            assertFalse(current.debandStrengthLevel.enabled)

            repo.setDebandStrength(DebandStrength.HIGH)
            assertEquals(DebandStrength.HIGH, store.data.first().debandStrengthLevel)

            repo.setPlaylistRepeatMode("LOOP_ONE")
            assertEquals("LOOP_ONE", store.data.first().playlistRepeatMode)

            repo.setStereoDownmix(true)
            assertTrue(store.data.first().stereoDownmix)

            repo.setEqualizerGains(listOf(3.04, 15.0, -20.0))
            val eqSaved = store.data.first().equalizerGains
            assertEquals(10, eqSaved.size)
            assertEquals(3.0, eqSaved[0], 0.001)
            assertEquals(12.0, eqSaved[1], 0.001)
            assertEquals(-12.0, eqSaved[2], 0.001)
            assertEquals(0.0, eqSaved[9], 0.001)

            // An all-zero curve is stored as an empty list to avoid wasting space on a meaningless long array.
            repo.setEqualizerGains(List(10) { 0.01 })
            assertTrue(store.data.first().equalizerGains.isEmpty())

            assertEquals(dev.gyro.core.model.RenderBackendMode.GPU, store.data.first().renderBackendMode)
            repo.setRenderBackend(dev.gyro.core.model.RenderBackendMode.GPU_NEXT)
            assertEquals("gpu-next", store.data.first().renderBackend)
            assertEquals(dev.gyro.core.model.RenderBackendMode.GPU_NEXT, store.data.first().renderBackendMode)

            repo.setGamutMappingMode(dev.gyro.core.model.GamutMappingMode.PERCEPTUAL)
            repo.setInverseToneMapping(true)
            repo.setSecondarySubtitlePositionPercent(18L)
            repo.setAudioNormalizeDownmix(true)
            repo.setDialogueBoost(true)
            repo.setHeadphoneCrossfeed(true)
            repo.setAudioChannelMode(AudioChannelMode.LEFT)
            val colorUpdated = store.data.first()
            assertEquals("perceptual", colorUpdated.gamutMappingMode)
            assertEquals(dev.gyro.core.model.GamutMappingMode.PERCEPTUAL, colorUpdated.gamutMapping)
            assertTrue(colorUpdated.inverseToneMapping)
            assertEquals(18L, colorUpdated.secondarySubtitlePositionPercent)
            assertTrue(colorUpdated.audioNormalizeDownmix)
            assertTrue(colorUpdated.dialogueBoost)
            assertTrue(colorUpdated.headphoneCrossfeed)
            assertEquals(AudioChannelMode.LEFT.persistedKey, colorUpdated.audioChannelMode)
            assertEquals(AudioChannelMode.LEFT, colorUpdated.audioChannelModeValue)

            val reloaded = newRepo(store, scope).awaitSettings {
                it.dialogueBoost && it.headphoneCrossfeed && it.audioChannelModeValue == AudioChannelMode.LEFT
            }
            assertTrue(reloaded.dialogueBoost)
            assertTrue(reloaded.headphoneCrossfeed)
            assertEquals(AudioChannelMode.LEFT, reloaded.audioChannelModeValue)
            assertEquals(AudioChannelMode.STEREO, AudioChannelMode.fromKey("unknown"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun perPageSortAndViewModePreferencesPersistIndependently() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "per_page_sort_view")
            val repo = newRepo(store, scope)
            val defaults = repo.settings.first()
            assertEquals(UserSettings.VIEW_MODE_GRID, defaults.localFolderViewMode)
            assertEquals("NAME_ASC", defaults.localFolderSortOrder)
            assertEquals(UserSettings.VIEW_MODE_LIST, defaults.folderDetailViewMode)
            assertEquals("DATE_MODIFIED_DESC", defaults.folderDetailSortOrder)
            assertEquals(UserSettings.VIEW_MODE_GRID, defaults.networkSourceViewMode)
            assertEquals("NAME_ASC", defaults.networkSourceSortOrder)
            assertEquals(UserSettings.VIEW_MODE_LIST, defaults.remoteBrowserViewMode)
            assertEquals("NAME_ASC", defaults.remoteBrowserSortOrder)
            assertEquals(UserSettings.VIEW_MODE_LIST, defaults.playlistViewMode)
            assertEquals("CREATED_AT_DESC", defaults.playlistSortOrder)
            assertEquals(UserSettings.VIEW_MODE_LIST, defaults.collectionDetailViewMode)
            assertEquals("CREATED_AT_DESC", defaults.collectionDetailSortOrder)
            assertEquals("NAME_ASC", defaults.subtitleFontsSortOrder)

            repo.setLocalFolderViewMode(UserSettings.VIEW_MODE_LIST)
            repo.setLocalFolderSortOrder("VIDEO_COUNT_DESC")
            repo.setFolderDetailViewMode(UserSettings.VIEW_MODE_GRID)
            repo.setFolderDetailSortOrder("SIZE_ASC")
            repo.setNetworkSourceViewMode(UserSettings.VIEW_MODE_LIST)
            repo.setNetworkSourceSortOrder("PROTOCOL_DESC")
            repo.setRemoteBrowserViewMode(UserSettings.VIEW_MODE_GRID)
            repo.setRemoteBrowserSortOrder("LATEST_DESC")
            repo.setPlaylistViewMode(UserSettings.VIEW_MODE_GRID)
            repo.setPlaylistSortOrder("NAME_ASC")
            repo.setCollectionDetailViewMode(UserSettings.VIEW_MODE_LIST)
            repo.setCollectionDetailSortOrder("ITEM_COUNT_DESC")
            repo.setSubtitleFontsSortOrder("SIZE_DESC")

            val reopened = newRepo(store, scope)
                .awaitSettings { it.subtitleFontsSortOrder == "SIZE_DESC" }
            assertEquals(UserSettings.VIEW_MODE_LIST, reopened.localFolderViewMode)
            assertEquals("VIDEO_COUNT_DESC", reopened.localFolderSortOrder)
            assertEquals(UserSettings.VIEW_MODE_GRID, reopened.folderDetailViewMode)
            assertEquals("SIZE_ASC", reopened.folderDetailSortOrder)
            assertEquals(UserSettings.VIEW_MODE_LIST, reopened.networkSourceViewMode)
            assertEquals("PROTOCOL_DESC", reopened.networkSourceSortOrder)
            assertEquals(UserSettings.VIEW_MODE_GRID, reopened.remoteBrowserViewMode)
            assertEquals("LATEST_DESC", reopened.remoteBrowserSortOrder)
            assertEquals(UserSettings.VIEW_MODE_GRID, reopened.playlistViewMode)
            assertEquals("NAME_ASC", reopened.playlistSortOrder)
            assertEquals(UserSettings.VIEW_MODE_LIST, reopened.collectionDetailViewMode)
            assertEquals("ITEM_COUNT_DESC", reopened.collectionDetailSortOrder)
            assertEquals("SIZE_DESC", reopened.subtitleFontsSortOrder)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aiSubtitleSettings_persistSanitizedValues() = runBlocking {
        val scope = newScope()
        try {
            val store = newStore(scope, "ai_subtitle")
            val repo = newRepo(store, scope)

            repo.setAiSubtitleEnabled(true)
            repo.updateAiSubtitleSettings {
                it.copy(
                    asrBaseUrl = "  https://api.siliconflow.cn/v1  ",
                    asrApiKey = "  sk-sf-123  ",
                    asrModel = "  FunAudioLLM/SenseVoiceSmall  ",
                    lookaheadWindowMs = 1_000L,
                    contextWindowLines = 99,
                )
            }

            val reopened = newRepo(store, scope)
                .awaitSettings { it.aiSubtitle.enabled && it.aiSubtitle.asrApiKey == "sk-sf-123" }
            assertTrue(reopened.aiSubtitle.enabled)
            assertEquals("https://api.siliconflow.cn/v1", reopened.aiSubtitle.asrBaseUrl)
            assertEquals("FunAudioLLM/SenseVoiceSmall", reopened.aiSubtitle.asrModel)
            assertEquals(4_000L, reopened.aiSubtitle.lookaheadWindowMs)
            assertEquals(10, reopened.aiSubtitle.contextWindowLines)
        } finally {
            scope.cancel()
        }
    }
}
