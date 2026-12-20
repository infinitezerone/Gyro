package dev.gyro.core.model

import kotlinx.serialization.Serializable

const val BACKUP_FILE_EXTENSION = "gyrobackup"
const val BACKUP_SCHEMA_VERSION = 1

/**
 * Metadata header stored inside `manifest.json` of a Gyro backup archive.
 */
@Serializable
data class BackupManifest(
    val schemaVersion: Int = BACKUP_SCHEMA_VERSION,
    val createdAtEpochMs: Long,
    val appVersionName: String = "",
    val hasEncryptedSecrets: Boolean = false,
    val historyCount: Int = 0,
    val remoteSourceCount: Int = 0,
    val favoriteCount: Int = 0,
    val skipProfileCount: Int = 0,
    val shaderCount: Int = 0,
    val fontCount: Int = 0,
    val externalSubtitleCount: Int = 0,
)

@Serializable
data class BackupRemoteSourceRecord(
    val id: String,
    val type: RemoteSourceType,
    val name: String,
    val host: String,
    val port: Int,
    val username: String = "",
    val isAnonymous: Boolean = false,
    val params: RemoteSourceParams,
    val createdAtEpochMs: Long = 0L,
)

@Serializable
data class BackupExternalSubtitleRef(
    val fileName: String,
    val title: String? = null,
)

@Serializable
data class BackupPlaybackHistoryRecord(
    val uriString: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val title: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isHdr: Boolean = false,
    val subtitleDelaySec: Double? = null,
    val audioDelaySec: Double? = null,
    val audioTrackId: Int? = null,
    val subtitleTrackId: Int? = null,
    val secondarySubtitleTrackId: Int? = null,
    val externalSubtitles: List<BackupExternalSubtitleRef> = emptyList(),
)

@Serializable
data class BackupFavoriteNodeRecord(
    val id: String,
    val parentId: String? = null,
    val isFolder: Boolean,
    val title: String,
    val targetUri: String = "",
    val createdAtEpochMs: Long,
)

@Serializable
data class BackupSkipProfileRecord(
    val scopeKey: String,
    val introStartMs: Long? = null,
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    val outroEndMs: Long? = null,
    val source: String,
    val updatedAt: Long,
)

/**
 * Unencrypted (or non-secret) backup payload stored in `payload.json`.
 * Passwords, custom auth headers, and API keys are stripped here and kept only inside
 * the encrypted `secrets.enc` entry when the user provides a backup passphrase.
 */
@Serializable
data class BackupPayload(
    val settings: UserSettings,
    val mpvConf: String? = null,
    val remoteSources: List<BackupRemoteSourceRecord> = emptyList(),
    val history: List<BackupPlaybackHistoryRecord> = emptyList(),
    val favorites: List<BackupFavoriteNodeRecord> = emptyList(),
    val skipProfiles: List<BackupSkipProfileRecord> = emptyList(),
)

/**
 * Sensitive credentials vault encrypted separately with the user's backup passphrase.
 */
@Serializable
data class BackupSecretVault(
    val remotePasswords: Map<String, String> = emptyMap(),
    val remoteCustomHeaders: Map<String, String> = emptyMap(),
    val historyHttpHeaders: Map<String, String> = emptyMap(),
    val onlineSubtitleApiKeys: Map<String, String> = emptyMap(),
    val customOnlineSubtitleApiKeys: Map<String, String> = emptyMap(),
)

data class BackupExportOptions(
    val passphrase: String = "",
    val includeFonts: Boolean = true,
)

data class BackupInspection(
    val manifest: BackupManifest,
) {
    val requiresPassphrase: Boolean
        get() = manifest.hasEncryptedSecrets
}

data class BackupRestoreSummary(
    val manifest: BackupManifest,
    val restoredSecrets: Boolean,
    val skippedSecretsDueToMissingPassphrase: Boolean,
    val restoredShaders: Int,
    val restoredFonts: Int,
    val restoredExternalSubtitles: Int,
)

data class BackupWebDavEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

sealed class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

class BackupInvalidArchiveException(
    message: String,
    cause: Throwable? = null,
) : BackupException(message, cause)

class BackupUnsupportedSchemaException(
    val schemaVersion: Int,
) : BackupException("Unsupported backup schema version: $schemaVersion")

class BackupPassphraseRequiredException :
    BackupException("Backup contains encrypted secrets; a passphrase is required to unlock them")

class BackupInvalidPassphraseException(
    cause: Throwable? = null,
) : BackupException("Incorrect backup passphrase", cause)
