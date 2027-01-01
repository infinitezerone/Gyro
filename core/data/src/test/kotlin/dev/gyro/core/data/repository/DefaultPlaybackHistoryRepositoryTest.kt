package dev.gyro.core.data.repository

import android.net.TestUri
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.data.identity.MediaIdentityResolver
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.testing.fakes.FakePlaybackHistoryDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultPlaybackHistoryRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun saveProgress_belowMinimumPosition_preservesExistingProgress() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
            val uri = TestUri("content://media/external/video/media/42")

            repo.saveProgress(uri, positionMs = 45_000L, durationMs = 120_000L, title = "Episode 1")
            advanceUntilIdle()
            assertEquals(45_000L, repo.getProgress(uri)?.positionMs)

            // A session-tracking checkpoint within the first 2 seconds must not erase existing valid progress (including the finished state) --
            // that is a normal checkpoint, not an accidental touch.
            repo.saveProgress(uri, positionMs = 500L, durationMs = 120_000L, title = "Episode 1")
            advanceUntilIdle()
            assertEquals(45_000L, repo.getProgress(uri)?.positionMs)

            // Record that never had valid progress: opening for 1 second and closing is an accidental touch and is dropped silently
            val accidentalUri = TestUri("content://media/external/video/media/43")
            repo.saveProgress(accidentalUri, positionMs = 500L, durationMs = 120_000L, title = "Accident")
            advanceUntilIdle()
            assertNull(repo.getProgress(accidentalUri))
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun saveProgress_rapidCalls_areSerializedAndDoNotReorder() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            var upsertCount = 0
            var deleteCount = 0
            val delayedDao = object : PlaybackHistoryDao {
                private val delegate = FakePlaybackHistoryDao()

                override fun observeRecentHistory(limit: Int) = delegate.observeRecentHistory(limit)
                override fun observeRecentNetworkHistory(limit: Int) = delegate.observeRecentNetworkHistory(limit)
                override fun observeAllHistory() = delegate.observeAllHistory()
                override suspend fun getByUri(uriString: String) = delegate.getByUri(uriString)
                override suspend fun getByIdentity(identity: String) = delegate.getByIdentity(identity)
                override suspend fun getAllHistory() = delegate.getAllHistory()
                override suspend fun upsert(history: PlaybackHistoryEntity) {
                    upsertCount++
                    // Delay odd writes so an unserialized second write/delete would finish first and be clobbered
                    if (upsertCount % 2 == 1) delay(200)
                    delegate.upsert(history)
                }
                override suspend fun upsertAll(histories: List<PlaybackHistoryEntity>) = delegate.upsertAll(histories)
                override suspend fun deleteByUri(uriString: String) {
                    deleteCount++
                    delegate.deleteByUri(uriString)
                }
                override suspend fun deleteByIdentity(identity: String) {
                    deleteCount++
                    delegate.deleteByIdentity(identity)
                }
                override suspend fun clearAll() = delegate.clearAll()
                override suspend fun clearAllExternalSubtitles() = delegate.clearAllExternalSubtitles()
                override suspend fun trimOldHistory(keepCount: Int) = delegate.trimOldHistory(keepCount)
            }

            val repo = DefaultPlaybackHistoryRepository(delayedDao, repoScope)
            val uri = TestUri("content://media/external/video/media/7")

            repo.saveProgress(uri, positionMs = 30_000L, durationMs = 100_000L, title = "Movie")
            repo.saveProgress(uri, positionMs = 10_000L, durationMs = 100_000L, title = "Movie")
            advanceUntilIdle()

            assertEquals(2, upsertCount)
            assertEquals(10_000L, repo.getProgress(uri)?.positionMs)

            repo.saveProgress(uri, positionMs = 40_000L, durationMs = 100_000L, title = "Movie")
            repo.saveProgress(uri, positionMs = 500L, durationMs = 100_000L, title = "Movie")
            advanceUntilIdle()

            // With valid progress already present, a <2s save is simply skipped (neither written nor deleted) and progress stays at 40s
            assertEquals(3, upsertCount)
            assertEquals(0, deleteCount)
            assertEquals(40_000L, repo.getProgress(uri)?.positionMs)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun progressMap_suppressesDuplicateEmissions() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        val rawFlow = MutableStateFlow<List<PlaybackHistoryEntity>>(emptyList())
        val dao = object : PlaybackHistoryDao by FakePlaybackHistoryDao() {
            override fun observeRecentHistory(limit: Int): Flow<List<PlaybackHistoryEntity>> = rawFlow
        }
        val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
        val emissions = mutableListOf<Map<String, PlaybackProgress>>()

        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.progressMap.collect { emissions.add(it) }
        }
        try {
            advanceUntilIdle()

            val entity = PlaybackHistoryEntity(
                uriString = "content://media/1",
                positionMs = 10_000L,
                durationMs = 60_000L,
                updatedAt = 1_000L,
                title = "Title A",
            )
            rawFlow.value = listOf(entity)
            advanceUntilIdle()
            // Duplicate mapped PlaybackProgress must be suppressed by distinctUntilChanged
            rawFlow.value = listOf(entity.copy())
            advanceUntilIdle()

            assertEquals(2, emissions.size)
        } finally {
            job.cancel()
            repoScope.cancel()
        }
    }

    @Test
    fun deleteProgress_removesEntryFromDao() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
            val uri = TestUri("https://example.com/live/stream.m3u8")

            repo.saveProgress(uri, positionMs = 0L, durationMs = 0L, title = "Live Stream")
            advanceUntilIdle()
            assertEquals("Live Stream", repo.getProgress(uri)?.title)

            repo.deleteProgress(uri)
            assertNull(repo.getProgress(uri))
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun saveProgress_preservesHttpHeadersAcrossProgressCheckpointsAndClearsWhenExplicit() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
            val uri = TestUri("https://cdn.example.com/live.m3u8")
            val headers = mapOf("Referer" to "https://player.example.com", "User-Agent" to "Gyro/1.0")

            repo.saveProgress(
                uri = uri,
                positionMs = 0L,
                durationMs = 0L,
                title = "Live",
                httpHeaders = headers,
            )
            advanceUntilIdle()
            assertEquals(headers, repo.getProgress(uri)?.httpHeaders)

            // List flows neither decrypt nor expose ciphertext request headers; decryption happens only on a single getProgress(uri) read
            assertEquals(emptyMap<String, String>(), repo.recentHistory.first().first().httpHeaders)
            assertEquals(emptyMap<String, String>(), repo.observeRecentNetworkHistory(4).first().first().httpHeaders)
            assertEquals("", repo.recentHistory.first().first().httpHeadersRaw)

            // Saving progress during playback (no new httpHeaders = null) must not erase previously stored custom request headers
            repo.saveProgress(
                uri = uri,
                positionMs = 15_000L,
                durationMs = 60_000L,
                title = "Live",
            )
            advanceUntilIdle()
            assertEquals(headers, repo.getProgress(uri)?.httpHeaders)

            // Explicitly passing emptyMap() clears stored headers and must not erase existing valid playback progress
            repo.saveProgress(
                uri = uri,
                positionMs = 0L,
                durationMs = 0L,
                title = "Live",
                httpHeaders = emptyMap(),
            )
            advanceUntilIdle()
            assertEquals(emptyMap<String, String>(), repo.getProgress(uri)?.httpHeaders)
            assertEquals(15_000L, repo.getProgress(uri)?.positionMs)
            assertEquals(60_000L, repo.getProgress(uri)?.durationMs)

            // Without request headers and with progress <2s the write is skipped to protect existing network stream checkpoints
            repo.saveProgress(
                uri = uri,
                positionMs = 0L,
                durationMs = 60_000L,
                title = "Live",
            )
            advanceUntilIdle()
            assertEquals(15_000L, repo.getProgress(uri)?.positionMs)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun saveProgress_persistsVideoDimensionsAndPreservesWhenMissing() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
            val uri = TestUri("gyrosmb://nas/anime/ep01.mkv")

            repo.saveProgress(
                uri = uri,
                positionMs = 12_000L,
                durationMs = 120_000L,
                title = "Episode 1",
                videoWidth = 1920,
                videoHeight = 1080,
                isHdr = true,
            )
            advanceUntilIdle()
            val saved = repo.getProgress(uri)
            assertEquals(1920, saved?.videoWidth)
            assertEquals(1080, saved?.videoHeight)
            assertEquals(true, saved?.isHdr)

            // Later saves without dimensions (e.g. during buffering or after a progress reset) must not erase the recorded resolution and HDR flag
            repo.saveProgress(
                uri = uri,
                positionMs = 24_000L,
                durationMs = 120_000L,
                title = "Episode 1",
            )
            advanceUntilIdle()
            val preserved = repo.getProgress(uri)
            assertEquals(1920, preserved?.videoWidth)
            assertEquals(1080, preserved?.videoHeight)
            assertEquals(true, preserved?.isHdr)

            // A new non-zero resolution overwrites the old value (including an HDR state change)
            repo.saveProgress(
                uri = uri,
                positionMs = 36_000L,
                durationMs = 120_000L,
                title = "Episode 1",
                videoWidth = 3840,
                videoHeight = 2160,
                isHdr = false,
            )
            advanceUntilIdle()
            val updated = repo.getProgress(uri)
            assertEquals(3840, updated?.videoWidth)
            assertEquals(2160, updated?.videoHeight)
            assertEquals(false, updated?.isHdr)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun saveProgress_persistsPerFileAudioAndSubtitleTrackIds() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
            val uri = TestUri("file:///movies/dual_audio.mkv")

            repo.saveProgress(
                uri = uri,
                positionMs = 45_000L,
                durationMs = 300_000L,
                title = "Movie",
                perFileState = dev.gyro.core.model.PerFilePlaybackState(
                    audioTrackId = 2,
                    subtitleTrackId = 0,
                    secondarySubtitleTrackId = null,
                ),
            )
            advanceUntilIdle()

            val loaded = repo.getProgress(uri)
            assertEquals(2, loaded?.perFileState?.audioTrackId)
            assertEquals(0, loaded?.perFileState?.subtitleTrackId)
            assertEquals(null, loaded?.perFileState?.secondarySubtitleTrackId)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun saveProgress_persistsAndClearsSecondarySubtitleTrackId() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope)
            val uri = TestUri("file:///movies/bilingual.mkv")

            repo.saveProgress(
                uri = uri,
                positionMs = 45_000L,
                durationMs = 300_000L,
                title = "Movie",
                perFileState = dev.gyro.core.model.PerFilePlaybackState(
                    audioTrackId = 1,
                    subtitleTrackId = 1,
                    secondarySubtitleTrackId = 2,
                ),
            )
            advanceUntilIdle()
            assertEquals(2, repo.getProgress(uri)?.perFileState?.secondarySubtitleTrackId)

            repo.saveProgress(
                uri = uri,
                positionMs = 60_000L,
                durationMs = 300_000L,
                title = "Movie",
                perFileState = dev.gyro.core.model.PerFilePlaybackState(
                    audioTrackId = 1,
                    subtitleTrackId = 1,
                    secondarySubtitleTrackId = null,
                ),
            )
            advanceUntilIdle()
            assertEquals(null, repo.getProgress(uri)?.perFileState?.secondarySubtitleTrackId)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun externalSubtitles_roundTripsAndGarbageCollectsOnDeleteAndClear() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        val storeDir = java.nio.file.Files.createTempDirectory("gyro_ext_sub_repo_test").toFile()
        try {
            val store = DefaultExternalSubtitleStore(storeDir, testDispatcher)
            val sub1File = java.io.File(storeDir, "src1.srt").apply {
                writeText("1\n00:00:01,000 --> 00:00:02,000\nOne\n")
            }
            val sub2File = java.io.File(storeDir, "src2.srt").apply {
                writeText("1\n00:00:01,000 --> 00:00:02,000\nTwo\n")
            }
            val p1 = store.importFromUri(TestUri("file://${sub1File.absolutePath}"))!!
            val p2 = store.importFromUri(TestUri("file://${sub2File.absolutePath}"))!!
            sub1File.delete()
            sub2File.delete()

            val dao = FakePlaybackHistoryDao()
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope, store)
            val uri1 = TestUri("file:///movies/a.mkv")
            val uri2 = TestUri("file:///movies/b.mkv")

            repo.saveProgress(
                uri = uri1,
                positionMs = 30_000L,
                durationMs = 120_000L,
                title = "A",
                perFileState = dev.gyro.core.model.PerFilePlaybackState(externalSubtitles = listOf(p1)),
            )
            repo.saveProgress(
                uri = uri2,
                positionMs = 30_000L,
                durationMs = 120_000L,
                title = "B",
                perFileState = dev.gyro.core.model.PerFilePlaybackState(externalSubtitles = listOf(p2)),
            )
            advanceUntilIdle()

            assertEquals(listOf(p1), repo.getProgress(uri1)?.perFileState?.externalSubtitles)
            assertEquals(2, store.measureUsage().second)

            repo.deleteProgress(uri1)
            advanceUntilIdle()
            assertNull(store.resolveFile(p1))
            assertEquals(1, store.measureUsage().second)

            repo.clearAllExternalSubtitles()
            advanceUntilIdle()
            assertEquals(emptyList<dev.gyro.core.model.PersistedExternalSubtitle>(), repo.getProgress(uri2)?.perFileState?.externalSubtitles)
            assertEquals(0, store.measureUsage().second)
        } finally {
            repoScope.cancel()
            storeDir.deleteRecursively()
        }
    }

    @Test
    fun saveProgress_sharesOneRecordAcrossUrisWithTheSameIdentity() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val resolver = object : MediaIdentityResolver {
                private fun identityFor(uri: String): String? =
                    if (uri.endsWith("video.mp4")) "local:shared" else null

                override suspend fun resolve(uriString: String): String? = identityFor(uriString)
                override fun resolveCachedOrStable(uriString: String): String? = identityFor(uriString)
            }
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope, identityResolver = resolver)
            val remote = TestUri("https://example.test/video.mp4")
            val local = TestUri("file:///storage/video.mp4")

            repo.saveProgress(remote, positionMs = 30_000L, durationMs = 120_000L, title = "Movie")
            advanceUntilIdle()
            repo.saveProgress(local, positionMs = 40_000L, durationMs = 120_000L, title = "Movie")
            advanceUntilIdle()

            assertEquals(40_000L, repo.getProgress(remote)?.positionMs)
            assertEquals(40_000L, repo.getProgress(local)?.positionMs)
            val row = dao.getAllHistory().single()
            assertEquals("local:shared", row.identity)
            assertEquals(local.toString(), row.uriString)

            repo.deleteProgress(remote)
            assertNull(repo.getProgress(local))
            assertEquals(0, dao.getAllHistory().size)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun saveProgress_promotesLegacyUriRowToFingerprintIdentityWithoutDuplicates() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val uri = TestUri("file:///storage/movie.mp4")
            dao.upsert(
                PlaybackHistoryEntity(
                    uriString = uri.toString(),
                    positionMs = 20_000L,
                    durationMs = 100_000L,
                    updatedAt = 1_000L,
                    title = "Movie",
                )
            )
            val resolver = MediaIdentityResolver { "local:promoted" }
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope, identityResolver = resolver)

            assertEquals(20_000L, repo.getProgress(uri)?.positionMs)
            repo.saveProgress(uri, positionMs = 25_000L, durationMs = 100_000L, title = "Movie")
            advanceUntilIdle()

            val rows = dao.getAllHistory()
            assertEquals(1, rows.size)
            assertEquals("local:promoted", rows.single().identity)
            assertEquals(25_000L, rows.single().positionMs)
        } finally {
            repoScope.cancel()
        }
    }

    @Test
    fun getProgress_usesLegacyLookupWithoutAwaitingLocalFingerprint() = runTest(testDispatcher) {
        val repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val dao = FakePlaybackHistoryDao()
            val uri = TestUri("file:///storage/movie.mp4")
            dao.upsert(
                PlaybackHistoryEntity(
                    uriString = uri.toString(),
                    positionMs = 20_000L,
                    durationMs = 100_000L,
                    updatedAt = 1_000L,
                    title = "Movie",
                )
            )
            val resolver = object : MediaIdentityResolver {
                override suspend fun resolve(uriString: String): String? =
                    error("getProgress must not await local fingerprint computation")

                override fun resolveCachedOrStable(uriString: String): String? = null
            }
            val repo = DefaultPlaybackHistoryRepository(dao, repoScope, identityResolver = resolver)

            assertEquals(20_000L, repo.getProgress(uri)?.positionMs)
        } finally {
            repoScope.cancel()
        }
    }
}
