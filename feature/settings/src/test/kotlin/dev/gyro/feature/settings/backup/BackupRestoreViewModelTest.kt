package dev.gyro.feature.settings.backup

import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.BackupRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.BackupExportOptions
import dev.gyro.core.model.BackupInspection
import dev.gyro.core.model.BackupInvalidPassphraseException
import dev.gyro.core.model.BackupManifest
import dev.gyro.core.model.BackupPassphraseRequiredException
import dev.gyro.core.model.BackupRestoreSummary
import dev.gyro.core.model.BackupWebDavEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.testing.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupRestoreViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun webDavSources_autoSelectsWebDavOnlyAndLoadsBackups() = runTest {
        val sources = listOf(
            RemoteSource("smb1", RemoteSourceType.SMB, "SMB", "192.168.1.2", 445),
            RemoteSource("dav1", RemoteSourceType.WEBDAV, "NAS", "nas.local", 5006, params = RemoteSourceParams.WebDav()),
        )
        val backupRepo = FakeBackupRepository()
        val vm = BackupRestoreViewModel(backupRepo, FakeRemoteSourceRepository(sources))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, state.webDavSources.size)
        assertEquals("dav1", state.selectedWebDavSourceId)
        assertEquals(1, state.webDavBackups.size)
        assertEquals("gyro-backup-1.gyrobackup", state.webDavBackups.first().name)
    }

    @Test
    fun addedWebDavSource_isAutoSelectedAfterReturningToBackup() = runTest {
        val old = RemoteSource(
            id = "dav-old",
            type = RemoteSourceType.WEBDAV,
            name = "Old NAS",
            host = "old.local",
            port = 80,
            params = RemoteSourceParams.WebDav(),
        )
        val repo = FakeRemoteSourceRepository(listOf(old))
        val vm = BackupRestoreViewModel(FakeBackupRepository(), repo)
        advanceUntilIdle()
        assertEquals("dav-old", vm.uiState.value.selectedWebDavSourceId)

        val added = old.copy(id = "dav-new", name = "New NAS", host = "new.local")
        repo.updateSources(listOf(old, added))
        advanceUntilIdle()

        assertEquals("dav-new", vm.uiState.value.selectedWebDavSourceId)
        assertEquals(2, vm.uiState.value.webDavSources.size)
    }

    @Test
    fun restoreWithEncryptedBackup_surfacesPassphraseErrorsAndAllowsSkipSecrets() = runTest {
        val backupRepo = FakeBackupRepository().apply {
            requiresPassphrase = true
            expectedPassphrase = "secret"
        }
        val vm = BackupRestoreViewModel(backupRepo, FakeRemoteSourceRepository(emptyList()))
        advanceUntilIdle()

        val uri = TestUri("content://doc/1")
        vm.inspectLocalUri(uri)
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.pendingRestore)
        assertTrue(vm.uiState.value.pendingRestore!!.inspection.requiresPassphrase)

        // Empty passphrase -> REQUIRED error keeps dialog open
        vm.confirmRestore(skipSecrets = false)
        advanceUntilIdle()
        assertEquals(RestorePassphraseError.REQUIRED, vm.uiState.value.pendingRestore?.passphraseError)

        // Wrong passphrase -> INCORRECT error keeps dialog open
        vm.setRestorePassphrase("wrong")
        vm.confirmRestore(skipSecrets = false)
        advanceUntilIdle()
        assertEquals(RestorePassphraseError.INCORRECT, vm.uiState.value.pendingRestore?.passphraseError)

        // Skip secrets -> succeeds and clears dialog
        vm.confirmRestore(skipSecrets = true)
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingRestore)
        val notice = vm.notices.first()
        assertEquals(BackupUiNotice.RestoreSuccess(skippedSecrets = true), notice)
    }

    @Test
    fun exportAndWebDavUpload_emitNoticesAndRefreshList() = runTest {
        val dav = RemoteSource("dav1", RemoteSourceType.WEBDAV, "NAS", "nas.local", 5006, params = RemoteSourceParams.WebDav())
        val backupRepo = FakeBackupRepository()
        val vm = BackupRestoreViewModel(backupRepo, FakeRemoteSourceRepository(listOf(dav)))
        advanceUntilIdle()

        vm.setIncludeFonts(false)
        vm.setExportPassphrase("p@ss")
        vm.exportToUri(TestUri("content://doc/out"))
        advanceUntilIdle()

        assertEquals(BackupExportOptions(passphrase = "p@ss", includeFonts = false), backupRepo.lastOptions)
        assertEquals(BackupUiNotice.ExportSuccess(historyCount = 3, remoteSourceCount = 1), vm.notices.first())

        vm.uploadToWebDav()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.webDavBackups.size)
        assertEquals(BackupUiNotice.WebDavUploadSuccess("gyro-backup-2.gyrobackup"), vm.notices.first())
    }

    private class FakeRemoteSourceRepository(
        initial: List<RemoteSource>,
    ) : RemoteSourceRepository {
        private val flow = MutableStateFlow(initial)
        override fun observeSources(): Flow<List<RemoteSource>> = flow
        override suspend fun getSource(id: String): RemoteSource? = flow.value.firstOrNull { it.id == id }
        override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
        override suspend fun deleteSource(id: String) {}

        fun updateSources(sources: List<RemoteSource>) {
            flow.value = sources
        }
    }

    private class FakeBackupRepository : BackupRepository {
        var requiresPassphrase = false
        var expectedPassphrase = ""
        var lastOptions: BackupExportOptions? = null
        private val entries = mutableListOf(
            BackupWebDavEntry("gyro-backup-1.gyrobackup", "/GyroBackups/gyro-backup-1.gyrobackup", 1024L, 1000L),
        )

        private fun sampleManifest() = BackupManifest(
            createdAtEpochMs = 1000L,
            hasEncryptedSecrets = requiresPassphrase,
            historyCount = 3,
            remoteSourceCount = 1,
        )

        override suspend fun exportToUri(uri: Uri, options: BackupExportOptions): Result<BackupManifest> {
            lastOptions = options
            return Result.success(sampleManifest())
        }

        override suspend fun inspectUri(uri: Uri): Result<BackupInspection> =
            Result.success(BackupInspection(sampleManifest()))

        override suspend fun restoreFromUri(
            uri: Uri,
            passphrase: String,
            skipSecrets: Boolean,
        ): Result<BackupRestoreSummary> {
            if (requiresPassphrase && passphrase.isEmpty() && !skipSecrets) {
                return Result.failure(BackupPassphraseRequiredException())
            }
            if (requiresPassphrase && passphrase != expectedPassphrase && !skipSecrets) {
                return Result.failure(BackupInvalidPassphraseException())
            }
            return Result.success(
                BackupRestoreSummary(
                    manifest = sampleManifest(),
                    restoredSecrets = requiresPassphrase && !skipSecrets,
                    skippedSecretsDueToMissingPassphrase = requiresPassphrase && skipSecrets,
                    restoredShaders = 0,
                    restoredFonts = 0,
                    restoredExternalSubtitles = 0,
                ),
            )
        }

        override suspend fun listWebDavBackups(sourceId: String, remoteDirectory: String): Result<List<BackupWebDavEntry>> =
            Result.success(entries.toList())

        override suspend fun uploadBackupToWebDav(
            sourceId: String,
            remoteDirectory: String,
            options: BackupExportOptions,
        ): Result<BackupWebDavEntry> {
            lastOptions = options
            val added = BackupWebDavEntry("gyro-backup-2.gyrobackup", "$remoteDirectory/gyro-backup-2.gyrobackup", 2048L, 2000L)
            entries.add(0, added)
            return Result.success(added)
        }

        override suspend fun inspectWebDavBackup(sourceId: String, remotePath: String): Result<BackupInspection> =
            Result.success(BackupInspection(sampleManifest()))

        override suspend fun restoreFromWebDav(
            sourceId: String,
            remotePath: String,
            passphrase: String,
            skipSecrets: Boolean,
        ): Result<BackupRestoreSummary> = restoreFromUri(TestUri("file://webdav"), passphrase, skipSecrets)
    }
}
