package dev.gyro.core.data.repository

import androidx.datastore.core.DataStore
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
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
    fun legacyJsonWithRemovedBackgroundPlayModeKeyStillLoadsCleanly() = runBlocking {
        val scope = newScope()
        try {
            val file = File(tempFolder.root, "legacy_bg_mode.json")
            file.writeText("""{"autoResume":false,"backgroundPlayMode":"audio_only","seekStepSeconds":15}""")
            val store = UserSettingsDataStoreFactory.createForFile(file, scope)
            val repo = newRepo(store, scope)

            val loaded = repo.awaitSettings { !it.autoResume && it.seekStepSeconds == 15 }
            assertFalse(loaded.autoResume)
            assertEquals(15, loaded.seekStepSeconds)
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
            // 三档写盘时同步维护 legacy 布尔镜像，保证降级或旧版本读取语义不变。
            assertTrue(restored.subAssOverride)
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
    fun legacySubAssOverrideBoolean_withoutModeKey_migratesToTriState() = runBlocking {
        val scope = newScope()
        try {
            // 旧版本写盘只有 legacy 布尔：读取不得抛异常（否则会触发 CorruptionHandler
            // 把全部设置重置），且 level 要按布尔派生。
            val file = File(tempFolder.root, "legacy_ass_override.json")
            file.writeText("""{"subAssOverride":true,"seekStepSeconds":15}""")
            val store = UserSettingsDataStoreFactory.createForFile(file, scope)
            val repo = newRepo(store, scope)

            val loaded = repo.awaitSettings { it.subAssOverrideLevel == SubAssOverrideMode.FORCE }
            assertEquals(SubAssOverrideMode.FORCE, loaded.subAssOverrideLevel)
            assertEquals(15, loaded.seekStepSeconds)

            // 写入三档后：新 key 与 legacy 布尔镜像同时存在。
            repo.setSubAssOverride(SubAssOverrideMode.SCALE_ONLY)
            val current = store.data.first()
            assertEquals("scale", current.subAssOverrideMode)
            assertTrue(current.subAssOverride)
            assertEquals(SubAssOverrideMode.SCALE_ONLY, current.subAssOverrideLevel)

            // 回到 RESPECT 时 legacy 镜像必须翻回 false。
            repo.setSubAssOverride(SubAssOverrideMode.RESPECT)
            assertFalse(store.data.first().subAssOverride)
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

            // 保存：名字去空白；同 id 再次保存是覆盖而不是追加。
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

            // 应用：越界值按与手动 setter 相同的 clamp 收敛；空颜色不覆盖当前值。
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

            // 删除后列表为空。
            repo.deleteSubtitleStylePreset("p1")
            assertTrue(store.data.first().subtitleStylePresets.isEmpty())

            // 回填并重建仓库：预设列表必须原样经过序列化 round-trip
            // （字段丢 key 或类型变化会触发 CorruptionHandler 全量重置）。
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
    fun legacyDebandBoolean_withoutStrengthKey_derivesLevelAndMirrorStaysInSync() = runBlocking {
        val scope = newScope()
        try {
            // 旧数据只有 deband 布尔：读取不得抛异常（否则触发 CorruptionHandler
            // 全量重置），强度按布尔派生（on = mpv 默认强度）。
            val file = File(tempFolder.root, "legacy_deband.json")
            file.writeText("""{"deband":true}""")
            val store = UserSettingsDataStoreFactory.createForFile(file, scope)
            val repo = newRepo(store, scope)

            val loaded = repo.awaitSettings { it.debandStrengthLevel == DebandStrength.MEDIUM }
            assertEquals(DebandStrength.MEDIUM, loaded.debandStrengthLevel)
            assertTrue(loaded.deband)

            // 写强度档位后：新 key 与 legacy 布尔镜像同步存在。
            repo.setDebandStrength(DebandStrength.LOW)
            var current = store.data.first()
            assertEquals("low", current.debandStrength)
            assertTrue(current.deband)

            // 回到 OFF 时 legacy 镜像必须翻回 false。
            repo.setDebandStrength(DebandStrength.OFF)
            current = store.data.first()
            assertEquals("off", current.debandStrength)
            assertFalse(current.deband)
            assertFalse(current.debandStrengthLevel.enabled)

            // 调用 setDeband(true/false) 也必须同步更新 debandStrength。
            repo.setDebandStrength(DebandStrength.HIGH)
            assertEquals(DebandStrength.HIGH, store.data.first().debandStrengthLevel)
            repo.setDeband(false)
            current = store.data.first()
            assertFalse(current.deband)
            assertEquals("off", current.debandStrength)
            assertEquals(DebandStrength.OFF, current.debandStrengthLevel)

            repo.setDeband(true)
            current = store.data.first()
            assertTrue(current.deband)
            assertEquals("medium", current.debandStrength)
            assertEquals(DebandStrength.MEDIUM, current.debandStrengthLevel)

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

            // 全零曲线归一为空列表保存，避免无意义长数组占空间。
            repo.setEqualizerGains(List(10) { 0.01 })
            assertTrue(store.data.first().equalizerGains.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
