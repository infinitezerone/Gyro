package dev.gyro.feature.remote

import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.DiscoverSmbHostsUseCase
import dev.gyro.core.domain.usecase.SaveRemoteSourceUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.junit.Assert.assertNotNull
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
    fun `new WebDAV editor starts with WebDAV params and its default port`() = runTest(testDispatcher) {
        val vm = editorViewModel(initialType = RemoteSourceType.WEBDAV)

        assertTrue(vm.state.value.isNew)
        assertTrue(vm.state.value.form.params is RemoteSourceParams.WebDav)
        assertEquals("80", vm.state.value.form.port)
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
            remoteSourceRepository = repo,
            sourceId = null,
        )

        vm.updateForm { it.copy(name = "NAS", host = "192.168.1.10", isAnonymous = true) }
        vm.testConnection()
        advanceUntilIdle()
        assertTrue(vm.state.value.testSucceeded)
        assertNull(vm.state.value.testError)

        // Changing only the display name keeps the passed test state
        vm.updateForm { it.copy(name = "Living Room NAS") }
        assertTrue(vm.state.value.testSucceeded)

        // Changing connection parameters such as host address resets the passed test state immediately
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
            remoteSourceRepository = repo,
            sourceId = null,
        )

        // Simulates typing a full URL character by character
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
            remoteSourceRepository = repo,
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

        // Saving after the user clears the name should fall back to host instead of blocking the save
        vm.updateForm { it.copy(name = "") }
        val savedId = vm.saveAndGetId()
        assertEquals("saved-1", savedId)
        assertEquals("nas.example.com", savedModel?.name)
    }

    @Test
    fun `bare host with port splits on focus loss without touching protocol or name`() = runTest(testDispatcher) {
        val vm = editorViewModel()
        vm.updateForm { it.copy(name = "My NAS") }
        vm.updateHostOrParseUrl("192.168.1.5:5005")
        // A bare address without a scheme is not split live while typing, avoiding truncation during character-by-character input
        assertEquals("192.168.1.5:5005", vm.state.value.form.host)

        vm.parseHostAddress()

        val form = vm.state.value.form
        assertEquals(RemoteSourceType.SMB, form.type)
        assertEquals("192.168.1.5", form.host)
        assertEquals("5005", form.port)
        assertEquals("My NAS", form.name)
    }

    @Test
    fun `bare host with port and path fills WebDAV base path on focus loss`() = runTest(testDispatcher) {
        val vm = editorViewModel()
        vm.updateForm { it.copy(params = RemoteSourceParams.WebDav(), isAnonymous = true) }

        vm.updateHostOrParseUrl("nas.local:5006/dav")
        vm.parseHostAddress()

        val form = vm.state.value.form
        assertEquals(RemoteSourceType.WEBDAV, form.type)
        assertEquals("nas.local", form.host)
        assertEquals("5006", form.port)
        assertEquals("/dav", form.basePath)
        assertTrue(form.isAnonymous)
    }

    @Test
    fun `plain host stays untouched and keeps manual port after focus loss`() = runTest(testDispatcher) {
        val vm = editorViewModel()
        vm.updateForm { it.copy(host = "nas.local", port = "5005") }

        vm.parseHostAddress()

        val form = vm.state.value.form
        assertEquals("nas.local", form.host)
        assertEquals("5005", form.port)
        assertEquals("", form.share)
        assertEquals("", form.basePath)
    }

    @Test
    fun `ambiguous addresses like unbracketed IPv6 or non-numeric suffix are not split`() = runTest(testDispatcher) {
        val vm = editorViewModel()

        vm.updateForm { it.copy(host = "fe80::1") }
        vm.parseHostAddress()
        assertEquals("fe80::1", vm.state.value.form.host)
        assertEquals("", vm.state.value.form.port)

        vm.updateForm { it.copy(host = "host:abc") }
        vm.parseHostAddress()
        assertEquals("host:abc", vm.state.value.form.host)

        vm.updateForm { it.copy(host = "[::1]:abc") }
        vm.parseHostAddress()
        assertEquals("[::1]:abc", vm.state.value.form.host)
    }

    @Test
    fun `UNC path fills SMB host and share on focus loss`() = runTest(testDispatcher) {
        val vm = editorViewModel()

        vm.updateForm { it.copy(host = "\\\\NAS\\media") }
        vm.parseHostAddress()

        val form = vm.state.value.form
        assertEquals(RemoteSourceType.SMB, form.type)
        assertEquals("NAS", form.host)
        assertEquals("media", form.share)
    }

    @Test
    fun `bracketed IPv6 with port and path splits on focus loss`() = runTest(testDispatcher) {
        val vm = editorViewModel()
        vm.updateForm { it.copy(params = RemoteSourceParams.WebDav(), isAnonymous = true) }

        vm.updateForm { it.copy(host = "[::1]:5005/dav") }
        vm.parseHostAddress()

        val form = vm.state.value.form
        assertEquals("::1", form.host)
        assertEquals("5005", form.port)
        assertEquals("/dav", form.basePath)
    }

    @Test
    fun `saveAndGetId normalizes bare host with port and share before saving`() = runTest(testDispatcher) {
        val saveUseCase = mockk<SaveRemoteSourceUseCase>()
        coEvery { saveUseCase.invoke(any(), any()) } answers { firstArg<RemoteSource>() }
        val vm = RemoteSourceEditorViewModel(
            saveSource = saveUseCase,
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = mockk<TestRemoteSourceUseCase>(relaxed = true),
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = stubRepo(),
            sourceId = null,
        )
        vm.updateForm { it.copy(isAnonymous = true) }
        vm.updateHostOrParseUrl("192.168.1.5:5005/media")

        vm.saveAndGetId()

        val form = vm.state.value.form
        assertEquals("192.168.1.5", form.host)
        assertEquals("5005", form.port)
        assertEquals("media", form.share)
        // On save the name falls back to the parsed host automatically
        assertEquals("192.168.1.5", form.name)
    }

    @Test
    fun `invalid port blocks save and testConnection while boundary ports pass`() = runTest(testDispatcher) {
        val saveUseCase = mockk<SaveRemoteSourceUseCase>()
        coEvery { saveUseCase.invoke(any(), any()) } answers { firstArg<RemoteSource>().copy(id = "saved-1") }
        val vm = RemoteSourceEditorViewModel(
            saveSource = saveUseCase,
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = mockk<TestRemoteSourceUseCase>(relaxed = true),
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = stubRepo(),
            sourceId = null,
        )
        vm.updateForm { it.copy(host = "nas.local", port = "99999", isAnonymous = true) }

        assertNull(vm.saveAndGetId())
        assertTrue(vm.state.value.hasInputError)
        coVerify(exactly = 0) { saveUseCase.invoke(any(), any()) }

        // The connection test is likewise rejected for an out-of-range port
        vm.updateForm { it.copy(port = "0") }
        vm.testConnection()
        advanceUntilIdle()
        assertFalse(vm.state.value.testSucceeded)
        assertTrue(vm.state.value.hasInputError)

        // Boundary ports are valid and the save is allowed
        vm.updateForm { it.copy(port = "65535") }
        assertEquals("saved-1", vm.saveAndGetId())
    }

    @Test
    fun `duplicate address asks for confirmation then force save succeeds`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow(
            listOf(
                RemoteSource(
                    id = "existing-1",
                    type = RemoteSourceType.SMB,
                    name = "Old NAS",
                    host = "192.168.1.5",
                    port = 5005,
                    username = "",
                    isAnonymous = true,
                )
            ),
        )
        val saveUseCase = mockk<SaveRemoteSourceUseCase>()
        coEvery { saveUseCase.invoke(any(), any()) } answers { firstArg<RemoteSource>().copy(id = "saved-1") }
        val vm = RemoteSourceEditorViewModel(
            saveSource = saveUseCase,
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = mockk<TestRemoteSourceUseCase>(relaxed = true),
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = object : RemoteSourceRepository {
                override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
                override suspend fun getSource(id: String): RemoteSource? = null
                override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
                override suspend fun deleteSource(id: String) = Unit
            },
            sourceId = null,
        )
        advanceUntilIdle()

        vm.updateForm { it.copy(host = "192.168.1.5", port = "5005", isAnonymous = true) }
        assertNull(vm.saveAndGetId())
        assertTrue(vm.state.value.pendingDuplicate)
        coVerify(exactly = 0) { saveUseCase.invoke(any(), any()) }

        // User taps 'save anyway' in the dialog -> force re-entry bypasses duplicate checking
        val savedId = vm.saveAndGetId(force = true)
        assertEquals("saved-1", savedId)
        assertFalse(vm.state.value.pendingDuplicate)

        // Cancelling the dialog clears the flag; later saves are not blocked
        vm.dismissSaveConfirm()
        assertFalse(vm.state.value.pendingDuplicate)
    }

    @Test
    fun `editing existing source does not conflict with its own address`() = runTest(testDispatcher) {
        val sourcesFlow = MutableStateFlow(
            listOf(
                RemoteSource(
                    id = "existing-1",
                    type = RemoteSourceType.SMB,
                    name = "NAS",
                    host = "192.168.1.5",
                    port = 5005,
                    username = "admin",
                    password = "pw",
                    hasPassword = true,
                )
            ),
        )
        val saveUseCase = mockk<SaveRemoteSourceUseCase>()
        coEvery { saveUseCase.invoke(any(), any()) } answers { firstArg<RemoteSource>() }
        val vm = RemoteSourceEditorViewModel(
            saveSource = saveUseCase,
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = mockk<TestRemoteSourceUseCase>(relaxed = true),
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = object : RemoteSourceRepository {
                override fun observeSources(): Flow<List<RemoteSource>> = sourcesFlow
                override suspend fun getSource(id: String): RemoteSource? = null
                override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
                override suspend fun deleteSource(id: String) = Unit
            },
            sourceId = "existing-1",
        )
        advanceUntilIdle()
        assertEquals("NAS", vm.state.value.form.name)

        // Rename save: address unchanged and self excluded, so no duplicate confirmation should trigger
        vm.updateForm { it.copy(name = "Renamed NAS") }
        assertEquals("existing-1", vm.saveAndGetId())
        assertFalse(vm.state.value.pendingDuplicate)
    }

    @Test
    fun `save without prior test runs the test first and saves on success`() = runTest(testDispatcher) {
        val testUseCase = mockk<TestRemoteSourceUseCase>(relaxed = true)
        val vm = RemoteSourceEditorViewModel(
            saveSource = mockk<SaveRemoteSourceUseCase>(relaxed = true),
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = testUseCase,
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = stubRepo(),
            sourceId = null,
        )
        vm.updateForm { it.copy(host = "nas.local", port = "5005", isAnonymous = true) }
        assertFalse(vm.state.value.testSucceeded)

        assertNotNull(vm.saveAndGetId())
        assertTrue(vm.state.value.testSucceeded)
        assertFalse(vm.state.value.pendingTestFailure)
        coVerify(exactly = 1) { testUseCase.invoke(any(), any()) }
    }

    @Test
    fun `save when test fails waits for confirmation then force save succeeds`() = runTest(testDispatcher) {
        val testUseCase = mockk<TestRemoteSourceUseCase>()
        coEvery { testUseCase.invoke(any(), any()) } throws RuntimeException("offline")
        val saveUseCase = mockk<SaveRemoteSourceUseCase>()
        coEvery { saveUseCase.invoke(any(), any()) } answers { firstArg<RemoteSource>().copy(id = "saved-1") }
        val vm = RemoteSourceEditorViewModel(
            saveSource = saveUseCase,
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = testUseCase,
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = stubRepo(),
            sourceId = null,
        )
        vm.updateForm { it.copy(host = "nas.local", port = "5005", isAnonymous = true) }

        // Automatic test fails: nothing stored; suspend for confirmation
        assertNull(vm.saveAndGetId())
        assertTrue(vm.state.value.pendingTestFailure)
        assertFalse(vm.state.value.testSucceeded)
        coVerify(exactly = 0) { saveUseCase.invoke(any(), any()) }

        // Cancelling the dialog clears the flag
        vm.dismissSaveConfirm()
        assertFalse(vm.state.value.pendingTestFailure)

        // 'Save anyway' force re-entry skips self-check and stores directly
        assertEquals("saved-1", vm.saveAndGetId(force = true))
        coVerify(exactly = 1) { saveUseCase.invoke(any(), any()) }
    }

    @Test
    fun `save after passed test does not re-run the test`() = runTest(testDispatcher) {
        val testUseCase = mockk<TestRemoteSourceUseCase>(relaxed = true)
        val vm = RemoteSourceEditorViewModel(
            saveSource = mockk<SaveRemoteSourceUseCase>(relaxed = true),
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = testUseCase,
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = stubRepo(),
            sourceId = null,
        )
        vm.updateForm { it.copy(host = "nas.local", port = "5005", isAnonymous = true) }
        assertNotNull(vm.saveAndGetId())

        // Changing only the display name does not change the connection signature: the second save does not re-test
        vm.updateForm { it.copy(name = "My NAS") }
        assertNotNull(vm.saveAndGetId())
        coVerify(exactly = 1) { testUseCase.invoke(any(), any()) }
    }

    @Test
    fun `selecting OpenList sets default port 5244 and pasting https url keeps OpenList type`() = runTest(testDispatcher) {
        val vm = editorViewModel()
        vm.updateType(RemoteSourceType.OPENLIST)

        val afterSelect = vm.state.value.form
        assertEquals(RemoteSourceType.OPENLIST, afterSelect.type)
        assertTrue(afterSelect.params is RemoteSourceParams.OpenList)
        assertEquals("5244", afterSelect.port)

        assertTrue(vm.applyServerUrl("https://alist.example.com/Movies"))
        val afterUrl = vm.state.value.form
        assertEquals(RemoteSourceType.OPENLIST, afterUrl.type)
        assertTrue(afterUrl.params is RemoteSourceParams.OpenList)
        assertTrue(afterUrl.useTls)
        assertEquals("443", afterUrl.port)
        assertEquals("/Movies", afterUrl.basePath)
    }

    private fun stubRepo(): RemoteSourceRepository = object : RemoteSourceRepository {
        override fun observeSources(): Flow<List<RemoteSource>> = MutableStateFlow(emptyList())
        override suspend fun getSource(id: String): RemoteSource? = null
        override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
        override suspend fun deleteSource(id: String) = Unit
    }

    private fun editorViewModel(
        repo: RemoteSourceRepository = stubRepo(),
        initialType: RemoteSourceType? = null,
    ): RemoteSourceEditorViewModel =
        RemoteSourceEditorViewModel(
            saveSource = mockk<SaveRemoteSourceUseCase>(relaxed = true),
            deleteSource = mockk<DeleteRemoteSourceUseCase>(relaxed = true),
            testSource = mockk<TestRemoteSourceUseCase>(relaxed = true),
            discoverSmbHostsUseCase = mockk<DiscoverSmbHostsUseCase>(relaxed = true),
            remoteSourceRepository = repo,
            sourceId = null,
            initialType = initialType,
        )
}
