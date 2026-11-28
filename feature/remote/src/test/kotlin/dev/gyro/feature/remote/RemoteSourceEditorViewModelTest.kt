package dev.gyro.feature.remote

import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.DiscoverSmbHostsUseCase
import dev.gyro.core.domain.usecase.ObserveRemoteSourcesUseCase
import dev.gyro.core.domain.usecase.SaveRemoteSourceUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.RemoteSource
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSourceEditorViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `testSucceeded survives name change but resets when connection fields change`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow<List<RemoteSource>>(emptyList())
        val repo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = null
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val testUseCase = mockk<TestRemoteSourceUseCase>()
        coEvery { testUseCase.invoke(any(), any()) } returns Unit

        val vm = RemoteSourceEditorViewModel(
            saveSource = mockk<SaveRemoteSourceUseCase>(relaxed = true),
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = testUseCase,
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            observeSources = ObserveRemoteSourcesUseCase(repo),
            sourceId = null,
        )

        vm.updateForm { it.copy(name = "NAS", host = "192.168.1.10", isAnonymous = true) }
        vm.testConnection()
        advanceUntilIdle()
        assertTrue(vm.state.value.testSucceeded)
        assertNull(vm.state.value.testError)

        // 仅修改显示名称时，保留已通过的测试状态
        vm.updateForm { it.copy(name = "Living Room NAS") }
        assertTrue(vm.state.value.testSucceeded)

        // 修改主机地址等连接参数后，立即重置测试通过状态
        vm.updateForm { it.copy(host = "192.168.1.20") }
        assertFalse(vm.state.value.testSucceeded)
    }

    @Test
    fun `typing full URL character-by-character splits cleanly on testConnection while pasting splits immediately`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow<List<RemoteSource>>(emptyList())
        val repo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = null
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val testUseCase = mockk<TestRemoteSourceUseCase>()
        coEvery { testUseCase.invoke(any(), any()) } returns Unit

        val vm = RemoteSourceEditorViewModel(
            saveSource = mockk<SaveRemoteSourceUseCase>(relaxed = true),
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = testUseCase,
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            observeSources = ObserveRemoteSourcesUseCase(repo),
            sourceId = null,
        )

        // 模拟逐字键入完整 URL
        val url = "http://127.0.0.1:18088/dav"
        var buffer = ""
        for (ch in url) {
            buffer += ch
            vm.updateHostOrParseUrl(buffer)
        }
        assertEquals(url, vm.state.value.form.host)

        vm.updateForm { it.copy(isAnonymous = true) }
        vm.testConnection()
        advanceUntilIdle()

        assertEquals(dev.gyro.core.model.RemoteSourceType.WEBDAV, vm.state.value.form.type)
        assertEquals("127.0.0.1", vm.state.value.form.host)
        assertEquals("18088", vm.state.value.form.port)
        assertEquals("/dav", vm.state.value.form.basePath)
        assertTrue(vm.state.value.testSucceeded)
    }

    @Test
    fun `applyServerUrl extracts userInfo credentials and saveAndGetId falls back blank name to host`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow<List<RemoteSource>>(emptyList())
        var savedModel: RemoteSource? = null
        val repo = object : RemoteSourceRepository {
            override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
            override suspend fun getSource(id: String): RemoteSource? = savedModel
            override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean): RemoteSource = source
            override suspend fun deleteSource(id: String) = Unit
        }
        val saveUseCase = mockk<SaveRemoteSourceUseCase>()
        coEvery { saveUseCase.invoke(any(), any()) } answers {
            val source = firstArg<RemoteSource>()
            savedModel = source.copy(id = "saved-1")
            savedModel!!
        }

        val vm = RemoteSourceEditorViewModel(
            saveSource = saveUseCase,
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = mockk<TestRemoteSourceUseCase>(relaxed = true),
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            observeSources = ObserveRemoteSourcesUseCase(repo),
            sourceId = null,
        )

        assertTrue(vm.applyServerUrl("https://gyro%40home:p%40ss123@nas.example.com:5006/dav"))
        val formAfterUrl = vm.state.value.form
        assertEquals(dev.gyro.core.model.RemoteSourceType.WEBDAV, formAfterUrl.type)
        assertEquals("nas.example.com", formAfterUrl.host)
        assertEquals("5006", formAfterUrl.port)
        assertEquals("/dav", formAfterUrl.basePath)
        assertTrue(formAfterUrl.useTls)
        assertFalse(formAfterUrl.isAnonymous)
        assertEquals("gyro@home", formAfterUrl.username)
        assertEquals(PasswordInputState.Editing("p@ss123"), formAfterUrl.passwordState)

        // 用户清空名称后保存，应自动使用 host 兜底而不是阻断保存
        vm.updateForm { it.copy(name = "") }
        val savedId = vm.saveAndGetId()
        assertEquals("saved-1", savedId)
        assertEquals("nas.example.com", savedModel?.name)
    }
}
