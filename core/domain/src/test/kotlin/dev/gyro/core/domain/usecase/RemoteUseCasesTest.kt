package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.remote.RemoteSubtitleFetcher
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteBrowser
import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.network.RemoteRelayServer
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test
    fun `save and delete invalidate browser cache and status store`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val statusStore = RemoteConnectionStatusStore().apply { markConnected("nas-1") }
        val invalidated = mutableListOf<String>()
        val dispatcher = object : RemoteBrowserDispatcher {
            override suspend fun browserFor(type: RemoteSourceType): RemoteBrowser = error("unused")
            override fun invalidateSource(sourceId: String) {
                invalidated += sourceId
            }
        }
        val relayScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relay = RemoteRelayServer(relayScope, Dispatchers.IO)
        val subtitleFetcher = mockk<RemoteSubtitleFetcher>(relaxed = true)
        try {
            val saveUseCase = SaveRemoteSourceUseCase(repo, statusStore, dispatcher, relay)
            val deleteUseCase = DeleteRemoteSourceUseCase(repo, statusStore, dispatcher, relay, subtitleFetcher)

            saveUseCase(sampleSource.copy(name = "NAS Updated"))
            assertEquals(listOf("nas-1"), invalidated)
            assertNull(statusStore.statuses.value["nas-1"])

            statusStore.markConnected("nas-1")
            deleteUseCase("nas-1")
            assertEquals(listOf("nas-1", "nas-1"), invalidated)
            assertNull(statusStore.statuses.value["nas-1"])
            assertNull(repo.getSource("nas-1"))
            coVerify(exactly = 1) { subtitleFetcher.clearSourceCache("nas-1") }
        } finally {
            relay.stop()
            relayScope.cancel()
        }
    }

    @Test
    fun `saving a display-only change keeps the active relay session`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val relay = mockk<RemoteRelayServer>(relaxed = true)
        val dispatcher = object : RemoteBrowserDispatcher {
            override suspend fun browserFor(type: RemoteSourceType): RemoteBrowser = error("unused")
        }
        val useCase = SaveRemoteSourceUseCase(repo, RemoteConnectionStatusStore(), dispatcher, relay)

        // 改名不应中断正在播放的流。
        useCase(sampleSource.copy(name = "NAS Renamed"))
        verify(exactly = 0) { relay.stopIfSource(any()) }

        // 连接参数变化必须让旧会话失效。
        useCase(sampleSource.copy(name = "NAS Renamed", port = 5006))
        verify(exactly = 1) { relay.stopIfSource("nas-1") }
    }

    @Test
    fun `browse use case records typed RemoteError on failure`() = runTest {
        val repo = FakeRemoteSourceRepo(listOf(sampleSource))
        val statusStore = RemoteConnectionStatusStore()
        val failingBrowser = object : RemoteBrowser {
            override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
                throw SocketTimeoutException("timed out")
            override suspend fun testConnection(source: RemoteSource) = Unit
        }
        val dispatcher = object : RemoteBrowserDispatcher {
            override suspend fun browserFor(type: RemoteSourceType): RemoteBrowser = failingBrowser
        }
        val useCase = BrowseRemoteDirectoryUseCase(repo, dispatcher, statusStore)

        val ex = runCatching { useCase("nas-1", "") }.exceptionOrNull()
        assertTrue(ex is RemoteOperationException)
        assertEquals(RemoteError.Timeout, (ex as RemoteOperationException).error)
        assertEquals(RemoteConnectionStatus.Failed(RemoteError.Timeout), statusStore.statuses.value["nas-1"])
    }
}
