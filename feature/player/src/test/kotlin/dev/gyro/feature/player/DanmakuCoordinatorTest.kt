package dev.gyro.feature.player

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.DanmakuRepository
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuItem
import dev.gyro.core.model.DanmakuMatch
import dev.gyro.core.model.DanmakuMatchState
import dev.gyro.core.model.DanmakuResult
import dev.gyro.core.model.DanmakuSourceType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DanmakuCoordinatorTest {

    private class FakeDanmakuRepository : DanmakuRepository {
        var gate: CompletableDeferred<DanmakuResult>? = null
        var lastClearedUri: String? = null
        var lastSavedOffset: Pair<String, Long>? = null
        var loadForMediaCalls: Int = 0

        override suspend fun loadForMedia(
            mediaUri: String,
            mediaTitle: String?,
            config: DanmakuConfig,
        ): DanmakuResult {
            loadForMediaCalls++
            gate?.let { return it.await() }
            return DanmakuResult(
                items = listOf(DanmakuItem(1_000L, "Auto item")),
                sourceType = DanmakuSourceType.DANDANPLAY,
                sourceLabel = "Show · EP01",
            )
        }

        override suspend fun searchAndLoad(
            mediaUri: String,
            query: String,
            episode: Int?,
            config: DanmakuConfig,
        ): DanmakuResult = DanmakuResult(
            items = listOf(DanmakuItem(2_000L, "Search hit: $query")),
            match = DanmakuMatch(
                chosen = DanmakuEpisodeCandidate(1, query, 101, "EP01"),
                candidates = listOf(DanmakuEpisodeCandidate(1, query, 101, "EP01")),
                state = DanmakuMatchState.AUTO_MATCHED,
            ),
            sourceType = DanmakuSourceType.DANDANPLAY,
            sourceLabel = "$query · EP01",
        )

        override suspend fun loadFromCandidate(
            mediaUri: String,
            candidate: DanmakuEpisodeCandidate,
            allCandidates: List<DanmakuEpisodeCandidate>,
            config: DanmakuConfig,
        ): DanmakuResult = DanmakuResult(
            items = listOf(DanmakuItem(3_000L, "Picked ${candidate.episodeTitle}")),
            match = DanmakuMatch(candidate, allCandidates, DanmakuMatchState.USER_OVERRIDE),
            sourceType = DanmakuSourceType.DANDANPLAY,
            sourceLabel = "${candidate.animeTitle} · ${candidate.episodeTitle}",
        )

        override suspend fun loadFromXmlUri(xmlUri: String, mediaUri: String?): DanmakuResult =
            DanmakuResult(
                items = listOf(DanmakuItem(500L, "XML item")),
                sourceType = DanmakuSourceType.LOCAL_XML,
                sourceLabel = "local.xml",
                localXmlUri = xmlUri,
            )

        override suspend fun saveTimeOffset(mediaUri: String, offsetMs: Long) {
            lastSavedOffset = mediaUri to offsetMs
        }

        override suspend fun clearBinding(mediaUri: String) {
            lastClearedUri = mediaUri
        }
    }

    @Test
    fun syncForMedia_discardsStaleResultAfterMediaSwitch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val repo = FakeDanmakuRepository()
        val deferredA = CompletableDeferred<DanmakuResult>()
        repo.gate = deferredA

        var activeUri: Uri? = TestUri("content://video/a")
        val coordinator = DanmakuCoordinator(
            repository = repo,
            scope = scope,
            activeUriProvider = { activeUri },
            effectiveTitleProvider = { "Video A" },
        )

        coordinator.syncForMedia(activeUri, enabled = true, config = DanmakuConfig())
        scope.advanceUntilIdle()
        assertTrue(coordinator.state.value.isLoading)

        // User switches to Video B before Video A's network call resolves.
        activeUri = TestUri("content://video/b")
        repo.gate = null
        coordinator.syncForMedia(activeUri, enabled = true, config = DanmakuConfig())
        scope.advanceUntilIdle()

        deferredA.complete(
            DanmakuResult(items = listOf(DanmakuItem(999L, "Stale A")), sourceType = DanmakuSourceType.DANDANPLAY)
        )
        scope.advanceUntilIdle()

        assertEquals(1, coordinator.state.value.items.size)
        assertEquals("Auto item", coordinator.state.value.items.single().text)
    }

    @Test
    fun adjustAndResetTimeOffset_persistsViaRepository() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val repo = FakeDanmakuRepository()
        val activeUri = TestUri("content://video/1")
        val coordinator = DanmakuCoordinator(
            repository = repo,
            scope = scope,
            activeUriProvider = { activeUri },
            effectiveTitleProvider = { "Video 1" },
        )

        coordinator.adjustTimeOffset(500L)
        scope.advanceUntilIdle()
        assertEquals(500L, coordinator.state.value.timeOffsetMs)
        assertEquals("content://video/1" to 500L, repo.lastSavedOffset)

        coordinator.resetTimeOffset()
        scope.advanceUntilIdle()
        assertEquals(0L, coordinator.state.value.timeOffsetMs)
        assertEquals("content://video/1" to 0L, repo.lastSavedOffset)
    }

    @Test
    fun syncForMedia_reloadsWhenConfigChangesUnlessLocalXml() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val repo = FakeDanmakuRepository()
        val activeUri = TestUri("content://video/cfg")
        val coordinator = DanmakuCoordinator(
            repository = repo,
            scope = scope,
            activeUriProvider = { activeUri },
            effectiveTitleProvider = { "Video Cfg" },
        )

        coordinator.syncForMedia(activeUri, enabled = true, config = DanmakuConfig())
        scope.advanceUntilIdle()
        assertEquals(1, repo.loadForMediaCalls)

        // Same config does not reload.
        coordinator.syncForMedia(activeUri, enabled = true, config = DanmakuConfig())
        scope.advanceUntilIdle()
        assertEquals(1, repo.loadForMediaCalls)

        // Updated endpoint triggers a reload.
        coordinator.syncForMedia(activeUri, enabled = true, config = DanmakuConfig(endpoint = "https://danmu.example.com"))
        scope.advanceUntilIdle()
        assertEquals(2, repo.loadForMediaCalls)
    }
}
