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
import kotlinx.coroutines.flow.emptyFlow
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
        override suspend fun listPage(source: RemoteSource, path: String, request: PageRequest): Page<RemoteFileEntry> =
            Page(emptyList(), nextOffset = null)
        override suspend fun peekCachedListing(
            sourceId: String,
            sourceType: RemoteSourceType,
            path: String,
        ): List<RemoteFileEntry>? = null
        override suspend fun testConnection(source: RemoteSource) = Unit
        override fun invalidateSource(sourceId: String) {
            invalidated += sourceId
        }
        override fun stopRelayIfSource(sourceId: String) {
            stoppedRelays += sourceId
        }
        override fun discoverSmbHosts(timeoutMs: Long): Flow<List<DiscoveredSmbHost>> = emptyFlow()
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

        // 改名不应中断正在播放的流。
        useCase(sampleSource.copy(name = "NAS Renamed"))
        assertTrue(access.stoppedRelays.isEmpty())

        // 连接参数变化必须让旧会话失效。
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
}
