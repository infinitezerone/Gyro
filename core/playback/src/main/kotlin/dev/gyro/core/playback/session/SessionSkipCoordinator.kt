package dev.gyro.core.playback.session

import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.model.SkipPlan
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipScopeKeys
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipSource
import dev.gyro.core.model.SkipTimeline
import dev.gyro.engine.api.PlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns intro/outro calibration resolution, persistence, and background/foreground auto-skip
 * execution across the active [PlaybackSession].
 */
internal class SessionSkipCoordinator(
    private val engine: PlayerEngine,
    private val settingsRepository: SettingsRepository,
    private val skipProfileRepository: SkipProfileRepository,
    private val sessionStateHolder: PlaybackSessionStateHolder,
    private val playlistStateHolder: PlaylistStateHolder,
    private val scope: CoroutineScope,
    private val onSkipToNext: () -> Boolean,
    private val onAutoSkipped: (SkipSegmentKind, Long, Long) -> Unit = { _, _, _ -> },
) : SessionSkipController {

    private val _currentProfile = MutableStateFlow<SkipProfile?>(null)
    override val currentProfile: StateFlow<SkipProfile?> = _currentProfile.asStateFlow()

    private val _suppressedAutoSkipKinds = MutableStateFlow<Set<SkipSegmentKind>>(emptySet())
    override val suppressedAutoSkipKinds: StateFlow<Set<SkipSegmentKind>> = _suppressedAutoSkipKinds.asStateFlow()

    private val calibrationOpen = MutableStateFlow(false)

    private val autoSkipLock = Any()
    private var autoSkipTrackedUri: String? = null
    private val autoSkippedKinds = mutableSetOf<SkipSegmentKind>()

    init {
        scope.launch {
            engine.currentUri
                .map { it?.toString().orEmpty() }
                .distinctUntilChanged()
                .collectLatest { uriString ->
                    synchronized(autoSkipLock) {
                        if (autoSkipTrackedUri != uriString) {
                            autoSkipTrackedUri = uriString
                            autoSkippedKinds.clear()
                            _suppressedAutoSkipKinds.value = emptySet()
                        }
                    }
                    _currentProfile.value = loadSkipProfile(uriString)
                }
        }

        val skipConfigFlow = combine(
            engine.state.map {
                Triple(
                    it.currentUri?.toString().orEmpty(),
                    it.durationMs,
                    it.abLoopASeconds >= 0.0 && it.abLoopBSeconds > it.abLoopASeconds,
                )
            }.distinctUntilChanged(),
            _currentProfile,
            settingsRepository.settings.map { it.skipIntroSeconds to it.skipOutroSeconds }.distinctUntilChanged(),
            calibrationOpen,
            sessionStateHolder.sessionActive,
        ) { mediaMeta, profile, skipSettings, isCalibrating, active ->
            val (uriString, durationMs, abLoopActive) = mediaMeta
            val (introSec, outroSec) = skipSettings
            val enabled = active && !isCalibrating && !abLoopActive
            val plan = if (enabled && uriString.isNotBlank() && durationMs > 0L) {
                SkipTimeline.plan(
                    durationMs = durationMs,
                    profile = profile,
                    globalIntroSeconds = introSec,
                    globalOutroSeconds = outroSec,
                )
            } else {
                SkipPlan()
            }
            Triple(uriString, plan, enabled)
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        scope.launch {
            combine(
                skipConfigFlow,
                engine.isPlaying,
            ) { config, isPlaying ->
                config to isPlaying
            }.distinctUntilChanged().flatMapLatest { (config, isPlaying) ->
                val (uriString, plan, enabled) = config
                if (!enabled || !isPlaying || !plan.hasAny) {
                    flowOf(null)
                } else {
                    engine.timePosMs.map { timePosMs ->
                        SkipTimeline.activeAt(plan, timePosMs)?.let { Triple(uriString, it, timePosMs) }
                    }
                }
            }.collect { match ->
                val (uriString, activeSkip, fromPositionMs) = match ?: return@collect
                val shouldSkip = synchronized(autoSkipLock) {
                    if (autoSkipTrackedUri != uriString) {
                        autoSkipTrackedUri = uriString
                        autoSkippedKinds.clear()
                    }
                    autoSkippedKinds.add(activeSkip.kind).also { added ->
                        if (added) {
                            _suppressedAutoSkipKinds.value = autoSkippedKinds.toSet()
                        }
                    }
                }
                if (shouldSkip) {
                    val targetMs = performSkipInternal(activeSkip.kind, activeSkip.range.endMs)
                    if (targetMs != null) {
                        onAutoSkipped(activeSkip.kind, fromPositionMs, targetMs)
                    }
                }
            }
        }
    }

    override fun saveCalibration(intro: SkipRange?, outro: SkipRange?) {
        val uriString = engine.currentUri.value?.toString().orEmpty()
        val scopeKey = skipScopeKey(uriString) ?: return
        scope.launch {
            val profile = SkipProfile(
                scopeKey = scopeKey,
                intro = intro?.takeIf { it.isValid },
                outro = outro?.takeIf { it.isValid },
                source = SkipSource.MANUAL,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            if (profile.hasAnyRange) {
                skipProfileRepository.save(profile)
                if (skipScopeKey(engine.currentUri.value?.toString().orEmpty()) == scopeKey) {
                    _currentProfile.value = profile
                }
            } else {
                skipProfileRepository.delete(scopeKey)
                if (skipScopeKey(engine.currentUri.value?.toString().orEmpty()) == scopeKey) {
                    _currentProfile.value = null
                }
            }
        }
    }

    override fun clearCalibration() {
        val scopeKey = skipScopeKey(engine.currentUri.value?.toString().orEmpty()) ?: return
        scope.launch {
            skipProfileRepository.delete(scopeKey)
            if (skipScopeKey(engine.currentUri.value?.toString().orEmpty()) == scopeKey) {
                _currentProfile.value = null
            }
        }
    }

    override fun performSkip(kind: SkipSegmentKind, endMs: Long) {
        performSkipInternal(kind, endMs)
    }

    private fun performSkipInternal(kind: SkipSegmentKind, endMs: Long): Long? {
        val durationMs = engine.state.value.durationMs
        return when (kind) {
            SkipSegmentKind.INTRO -> {
                val targetMs = endMs.coerceAtLeast(0L)
                engine.seekTo(targetMs)
                targetMs
            }
            SkipSegmentKind.OUTRO -> {
                val hasPostCredits = durationMs > 0L && endMs < durationMs - POST_CREDITS_THRESHOLD_MS
                val repeatMode = playlistStateHolder.repeatMode.value
                val sleepMode = sessionStateHolder.sleepTimerMode.value
                val canAdvance = playlistStateHolder.hasNext &&
                    repeatMode != PlaylistRepeatMode.STOP &&
                    repeatMode != PlaylistRepeatMode.LOOP_ONE &&
                    sleepMode !is SleepTimerMode.EndOfCurrentEpisode
                when {
                    hasPostCredits -> {
                        val targetMs = endMs.coerceAtLeast(0L)
                        engine.seekTo(targetMs)
                        targetMs
                    }
                    canAdvance -> {
                        onSkipToNext()
                        null
                    }
                    durationMs > 0L -> {
                        val targetMs = (durationMs - OUTRO_END_MARGIN_MS).coerceAtLeast(0L)
                        engine.seekTo(targetMs)
                        targetMs
                    }
                    else -> null
                }
            }
        }
    }

    override fun undoAutoSkip(kind: SkipSegmentKind, fromPositionMs: Long) {
        markKindHandledForCurrentItem(kind)
        engine.seekTo(fromPositionMs.coerceAtLeast(0L))
    }

    override fun suppressAutoSkipForCurrentItem(kind: SkipSegmentKind) {
        markKindHandledForCurrentItem(kind)
    }

    private fun markKindHandledForCurrentItem(kind: SkipSegmentKind) {
        val uriString = engine.currentUri.value?.toString().orEmpty()
        synchronized(autoSkipLock) {
            if (uriString.isNotBlank()) {
                if (autoSkipTrackedUri != uriString) {
                    autoSkipTrackedUri = uriString
                    autoSkippedKinds.clear()
                }
                autoSkippedKinds.add(kind)
                _suppressedAutoSkipKinds.value = autoSkippedKinds.toSet()
            }
        }
    }

    override fun setCalibrationOpen(open: Boolean) {
        calibrationOpen.value = open
    }

    fun reset() {
        calibrationOpen.value = false
        synchronized(autoSkipLock) {
            autoSkipTrackedUri = null
            autoSkippedKinds.clear()
            _suppressedAutoSkipKinds.value = emptySet()
        }
    }

    private suspend fun loadSkipProfile(uriString: String): SkipProfile? {
        if (uriString.isBlank()) return null
        return skipProfileRepository.resolve(skipScopeKey(uriString))
    }

    private fun skipScopeKey(uriString: String): String? {
        if (uriString.isBlank()) return null
        val item = playlistStateHolder.items.value.firstOrNull { it.uriString == uriString }
        return SkipScopeKeys.series(
            uriString = uriString,
            folderName = item?.folderName.orEmpty(),
            folderKey = item?.folderKey,
        )
    }

    private companion object {
        const val POST_CREDITS_THRESHOLD_MS = 3_000L
        const val OUTRO_END_MARGIN_MS = 500L
    }
}

internal object NoOpSkipProfileRepository : SkipProfileRepository {
    override suspend fun resolve(scopeKey: String?): SkipProfile? = null
    override suspend fun get(scopeKey: String): SkipProfile? = null
    override suspend fun save(profile: SkipProfile) = Unit
    override suspend fun delete(scopeKey: String) = Unit
}
