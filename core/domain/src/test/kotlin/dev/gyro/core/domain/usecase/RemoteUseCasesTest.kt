package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.remote.RemoteSubtitleFetcher
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.Page
import dev.gyro.core.model.PageRequest
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import io.mockk.coVerify
import io.mockk.mockk
import java.net.SocketTimeoutException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteUseCasesTest {

    private val sampleSource = RemoteSource(
        id = "nas-1",
        type = RemoteSourceType.WEBDAV,
        name = "NAS",
        host = "192.168.1.10",
        port = 5005,
    )

    private class FakeRemoteSourceRepo(initial: List<RemoteSource> = emptyList()) : RemoteSourceRepository {
        private val sources = MutableStateFlow(initial)
        override fun observeSources(): Flow<List<RemoteSource>> = sources
        override suspend fun getSource(id: String): RemoteSource? = sources.value.firstOrNull { it.id == id }
        override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean): RemoteSource {
            val saved = if (source.id.isBlank()) source.copy(id = "generated-1") else source
            sources.value = sources.value.filterNot { it.id == saved.id } + saved
            return saved
        }
        override suspend fun deleteSource(id: String) {
            sources.value = sources.value.filterNot { it.id == id }
        }
    }

    private class FakeRemoteAccessRepo(
        private val onList: suspend (RemoteSource, String) -> List<RemoteFileEntry> = { _, _ -> emptyList() },
        private val errorMapper: (Throwable) -> RemoteError = { RemoteError.Unknown() },
    ) : RemoteAccessRepository {
        val invalidated = mutableListOf<String>()
        val stoppedRelays = mutableListOf<String>()

        override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> = onList(source, path)
        var pageResult: Page<RemoteFileEntry> = Page(emptyList(), nextOffset = null)
        var cachedListing: List<RemoteFileEntry>? = null
        var testConnectionError: Throwable? = null
        var lastTestedSource: RemoteSource? = null

        override suspend fun listPage(source: RemoteSource, path: String, request: PageRequest): Page<RemoteFileEntry> =
            pageResult
        override suspend fun peekCachedListing(
            sourceId: String,
            sourceType: RemoteSourceType,
            path: String,
        ): List<RemoteFileEntry>? = cachedListing
        override suspend fun testConnection(source: RemoteSource) {
            lastTestedSource = source
            testConnectionError?.let { throw it }
        }
        override fun invalidateSource(sourceId: String) {
            invalidated += sourceId
        }
        override fun stopRelayIfSource(sourceId: String) {
            stoppedRelays += sourceId
        }
        override fun discoverSmbHosts(timeoutMs: Long): Flow<List<DiscoveredSmbHost>> = flowOf(emptyList())
        override fun mapError(error: Throwable): RemoteError = errorMapper(error)
    }

    @Test
    fun `save and delete invalidate browser cache and status store`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val statusStore = RemoteConnectionStatusStore().apply { markConnected("nas-1") }
        val access = FakeRemoteAccessRepo()
        val subtitleFetcher = mockk<RemoteSubtitleFetcher>(relaxed = true)
        val saveUseCase = SaveRemoteSourceUseCase(repo, statusStore, access)
        val deleteUseCase = DeleteRemoteSourceUseCase(repo, statusStore, access, subtitleFetcher)

        saveUseCase(sampleSource.copy(name = "NAS Updated"))
        assertEquals(listOf("nas-1"), access.invalidated)
        assertNull(statusStore.statuses.value["nas-1"])

        statusStore.markConnected("nas-1")
        deleteUseCase("nas-1")
        assertEquals(listOf("nas-1", "nas-1"), access.invalidated)
        assertEquals(listOf("nas-1"), access.stoppedRelays)
        assertNull(statusStore.statuses.value["nas-1"])
        assertNull(repo.getSource("nas-1"))
        coVerify(exactly = 1) { subtitleFetcher.clearSourceCache("nas-1") }
    }

    @Test
    fun `saving a display-only change keeps the active relay session`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val access = FakeRemoteAccessRepo()
        val useCase = SaveRemoteSourceUseCase(repo, RemoteConnectionStatusStore(), access)

        // Renaming must not interrupt a playing stream.
        useCase(sampleSource.copy(name = "NAS Renamed"))
        assertTrue(access.stoppedRelays.isEmpty())

        // A connection parameter change must invalidate the old session.
        useCase(sampleSource.copy(name = "NAS Renamed", port = 5006))
        assertEquals(listOf("nas-1"), access.stoppedRelays)
    }

    @Test
    fun `browse use case records typed RemoteError on failure`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val statusStore = RemoteConnectionStatusStore()
        val access = FakeRemoteAccessRepo(
            onList = { _, _ -> throw SocketTimeoutException("timed out") },
            errorMapper = { t -> if (t is SocketTimeoutException) RemoteError.Timeout else RemoteError.Unknown() },
        )
        val useCase = BrowseRemoteDirectoryUseCase(repo, access, statusStore)

        val ex = runCatching { useCase("nas-1", "") }.exceptionOrNull()
        assertTrue(ex is RemoteOperationException)
        assertEquals(RemoteError.Timeout, (ex as RemoteOperationException).error)
        assertEquals(RemoteConnectionStatus.Failed(RemoteError.Timeout), statusStore.statuses.value["nas-1"])
    }

    @Test
    fun `browse sorts directories first and supports page peek and missing source`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val statusStore = RemoteConnectionStatusStore()
        val access = FakeRemoteAccessRepo(
            onList = { _, _ ->
                listOf(
                    RemoteFileEntry(name = "b.mp4", path = "/b.mp4", isDirectory = false),
                    RemoteFileEntry(name = "Shows", path = "/Shows", isDirectory = true),
                    RemoteFileEntry(name = "a.mp4", path = "/a.mp4", isDirectory = false),
                )
            },
        )
        val useCase = BrowseRemoteDirectoryUseCase(repo, access, statusStore)

        assertEquals(
            listOf("Shows", "a.mp4", "b.mp4"),
            useCase("nas-1", "").map { it.name },
        )
        access.pageResult = Page(
            listOf(RemoteFileEntry(name = "c.mp4", path = "/c.mp4", isDirectory = false)),
            nextOffset = null,
        )
        assertEquals("c.mp4", useCase.page("nas-1", "", 0, 20).items.single().name)
        access.cachedListing = listOf(
            RemoteFileEntry(name = "z.mp4", path = "/z.mp4", isDirectory = false),
            RemoteFileEntry(name = "Clips", path = "/Clips", isDirectory = true),
        )
        assertEquals(listOf("Clips", "z.mp4"), useCase.peek("nas-1", "")!!.map { it.name })
        assertNull(useCase.peek("missing", ""))
        val missing = runCatching { useCase.page("missing", "", 0, 20) }.exceptionOrNull()
        assertTrue(missing is RemoteOperationException)
    }

    @Test
    fun `test remote source preserves password and records connection status`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource.copy(password = "secret")))
        val statusStore = RemoteConnectionStatusStore()
        val access = FakeRemoteAccessRepo()
        val useCase = TestRemoteSourceUseCase(access, repo, statusStore)

        useCase(sampleSource.copy(password = ""), preserveExistingPassword = true)
        assertEquals("secret", access.lastTestedSource?.password)
        assertEquals(RemoteConnectionStatus.Connected, statusStore.statuses.value["nas-1"])

        access.testConnectionError = SocketTimeoutException("timed out")
        val failed = runCatching { useCase(sampleSource) }.exceptionOrNull()
        assertTrue(failed is RemoteOperationException)
        assertTrue(statusStore.statuses.value["nas-1"] is RemoteConnectionStatus.Failed)
    }

    @Test
    fun `discover smb hosts delegates to remote access`() = runTest {
        val access = FakeRemoteAccessRepo()
        val useCase = DiscoverSmbHostsUseCase(access)
        assertTrue(useCase().first().isEmpty())
    }
}
