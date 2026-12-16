package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.BackupExportOptions
import dev.gyro.core.model.BackupInspection
import dev.gyro.core.model.BackupManifest
import dev.gyro.core.model.BackupRestoreSummary
import dev.gyro.core.model.BackupWebDavEntry

/**
 * Exports and restores Gyro settings, playback history, remote sources, favorites, skip profiles,
 * `mpv.conf`, custom shaders, subtitle fonts, and referenced external subtitles.
 */
interface BackupRepository {

    suspend fun exportToUri(
        uri: Uri,
        options: BackupExportOptions = BackupExportOptions(),
    ): Result<BackupManifest>

    suspend fun inspectUri(uri: Uri): Result<BackupInspection>

    suspend fun restoreFromUri(
        uri: Uri,
        passphrase: String = "",
        skipSecrets: Boolean = false,
    ): Result<BackupRestoreSummary>

    suspend fun listWebDavBackups(
        sourceId: String,
        remoteDirectory: String = DEFAULT_WEBDAV_BACKUP_DIR,
    ): Result<List<BackupWebDavEntry>>

    suspend fun uploadBackupToWebDav(
        sourceId: String,
        remoteDirectory: String = DEFAULT_WEBDAV_BACKUP_DIR,
        options: BackupExportOptions = BackupExportOptions(),
    ): Result<BackupWebDavEntry>

    suspend fun inspectWebDavBackup(
        sourceId: String,
        remotePath: String,
    ): Result<BackupInspection>

    suspend fun restoreFromWebDav(
        sourceId: String,
        remotePath: String,
        passphrase: String = "",
        skipSecrets: Boolean = false,
    ): Result<BackupRestoreSummary>

    companion object {
        const val DEFAULT_WEBDAV_BACKUP_DIR = "/GyroBackups"
    }
}
