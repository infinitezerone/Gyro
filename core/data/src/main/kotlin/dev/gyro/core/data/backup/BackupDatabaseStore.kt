package dev.gyro.core.data.backup

import dev.gyro.core.database.dao.BackupDao
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.dao.SkipProfileDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity
import dev.gyro.core.database.entity.SkipProfileEntity
import dev.gyro.core.model.BackupExternalSubtitleRef
import dev.gyro.core.model.BackupFavoriteNodeRecord
import dev.gyro.core.model.BackupPlaybackHistoryRecord
import dev.gyro.core.model.BackupRemoteSourceRecord
import dev.gyro.core.model.BackupSecretVault
import dev.gyro.core.model.BackupSkipProfileRecord
import dev.gyro.core.model.PersistedExternalSubtitle
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceParamsCodec
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteCredentialsCipher
import javax.inject.Inject
import javax.inject.Singleton

internal data class DatabaseBackupSnapshot(
    val remoteSources: List<BackupRemoteSourceRecord>,
    val history: List<BackupPlaybackHistoryRecord>,
    val favorites: List<BackupFavoriteNodeRecord>,
    val skipProfiles: List<BackupSkipProfileRecord>,
    val remotePasswords: Map<String, String>,
    val remoteCustomHeaders: Map<String, String>,
    val historyHttpHeaders: Map<String, String>,
)

/**
 * Reads and atomically replaces the four user-owned Room tables for backup/restore, handling
 * Keystore credential re-encryption and parent-first topological ordering of `favorite_nodes`.
 */
@Singleton
class BackupDatabaseStore @Inject constructor(
    private val historyDao: PlaybackHistoryDao,
    private val remoteSourceDao: RemoteSourceDao,
    private val favoriteNodeDao: FavoriteNodeDao,
    private val skipProfileDao: SkipProfileDao,
    private val backupDao: BackupDao,
    private val cipher: RemoteCredentialsCipher,
) {

    internal suspend fun readSnapshot(): DatabaseBackupSnapshot {
        val remotePasswords = linkedMapOf<String, String>()
        val remoteCustomHeaders = linkedMapOf<String, String>()
        val remoteSources = remoteSourceDao.getAll().mapNotNull { entity ->
            toBackupRemoteSource(entity, remotePasswords, remoteCustomHeaders)
        }

        val historyHttpHeaders = linkedMapOf<String, String>()
        val history = historyDao.getAllHistory().map { entity ->
            toBackupHistory(entity, historyHttpHeaders)
        }

        val favorites = favoriteNodeDao.getAll().map { entity ->
            BackupFavoriteNodeRecord(
                id = entity.id,
                parentId = entity.parentId,
                isFolder = entity.isFolder,
                title = entity.title,
                targetUri = entity.targetUri,
                createdAtEpochMs = entity.createdAtEpochMs,
            )
        }

        val skipProfiles = skipProfileDao.getAllProfiles().map { entity ->
            BackupSkipProfileRecord(
                scopeKey = entity.scopeKey,
                introStartMs = entity.introStartMs,
                introEndMs = entity.introEndMs,
                outroStartMs = entity.outroStartMs,
                outroEndMs = entity.outroEndMs,
                source = entity.source,
                updatedAt = entity.updatedAt,
            )
        }

        return DatabaseBackupSnapshot(
            remoteSources = remoteSources,
            history = history,
            favorites = favorites,
            skipProfiles = skipProfiles,
            remotePasswords = remotePasswords,
            remoteCustomHeaders = remoteCustomHeaders,
            historyHttpHeaders = historyHttpHeaders,
        )
    }

    suspend fun replaceAll(
        remoteSources: List<BackupRemoteSourceRecord>,
        history: List<BackupPlaybackHistoryRecord>,
        favorites: List<BackupFavoriteNodeRecord>,
        skipProfiles: List<BackupSkipProfileRecord>,
        vault: BackupSecretVault?,
    ) {
        val remoteEntities = remoteSources.map { record ->
            toRemoteSourceEntity(record, vault)
        }
        val historyEntities = history.map { record ->
            toHistoryEntity(record, vault)
        }
        val orderedFavorites = orderFavoritesParentFirst(favorites)
        val skipEntities = skipProfiles.map { record ->
            SkipProfileEntity(
                scopeKey = record.scopeKey,
                introStartMs = record.introStartMs,
                introEndMs = record.introEndMs,
                outroStartMs = record.outroStartMs,
                outroEndMs = record.outroEndMs,
                source = record.source,
                updatedAt = record.updatedAt,
            )
        }

        backupDao.replaceAll(
            history = historyEntities,
            remoteSources = remoteEntities,
            favorites = orderedFavorites,
            skipProfiles = skipEntities,
        )
    }

    private fun toBackupRemoteSource(
        entity: RemoteSourceEntity,
        remotePasswords: MutableMap<String, String>,
        remoteCustomHeaders: MutableMap<String, String>,
    ): BackupRemoteSourceRecord? {
        val parsedType = runCatching { RemoteSourceType.valueOf(entity.type) }.getOrNull() ?: return null
        val decodedParams = RemoteSourceParamsCodec.decode(entity.paramsJson)
            ?.takeIf { it.kind == parsedType }
            ?: RemoteSourceParams.defaultFor(parsedType)
        val cleanParams = (decodedParams as? RemoteSourceParams.WebDav)?.copy(customHeaders = "") ?: decodedParams

        if (!entity.isAnonymous && entity.passwordCipher.isNotEmpty()) {
            val plainPassword = cipher.decrypt(entity.passwordCipher)
            if (plainPassword.isNotEmpty()) {
                remotePasswords[entity.id] = plainPassword
            }
        }
        if (entity.customHeaders.isNotEmpty()) {
            val plainHeaders = cipher.decryptPrefixed(entity.customHeaders)
            if (plainHeaders.isNotEmpty()) {
                remoteCustomHeaders[entity.id] = plainHeaders
            }
        }

        return BackupRemoteSourceRecord(
            id = entity.id,
            type = parsedType,
            name = entity.name,
            host = entity.host,
            port = entity.port,
            username = entity.username,
            isAnonymous = entity.isAnonymous,
            params = cleanParams,
            createdAtEpochMs = entity.createdAtEpochMs,
        )
    }

    private fun toBackupHistory(
        entity: PlaybackHistoryEntity,
        historyHttpHeaders: MutableMap<String, String>,
    ): BackupPlaybackHistoryRecord {
        if (entity.httpHeadersRaw.isNotEmpty()) {
            val plain = cipher.decryptPrefixed(entity.httpHeadersRaw)
            if (plain.isNotEmpty()) {
                historyHttpHeaders[entity.uriString] = plain
            }
        }
        val subs = PersistedExternalSubtitle.parse(entity.externalSubtitlesRaw.orEmpty()).map { sub ->
            BackupExternalSubtitleRef(fileName = sub.fileName, title = sub.title)
        }
        return BackupPlaybackHistoryRecord(
            uriString = entity.uriString,
            positionMs = entity.positionMs,
            durationMs = entity.durationMs,
            updatedAt = entity.updatedAt,
            title = entity.title,
            videoWidth = entity.videoWidth,
            videoHeight = entity.videoHeight,
            isHdr = entity.isHdr,
            subtitleDelaySec = entity.subtitleDelaySec,
            audioDelaySec = entity.audioDelaySec,
            audioTrackId = entity.audioTrackId,
            subtitleTrackId = entity.subtitleTrackId,
            secondarySubtitleTrackId = entity.secondarySubtitleTrackId,
            externalSubtitles = subs,
        )
    }

    private fun toRemoteSourceEntity(
        record: BackupRemoteSourceRecord,
        vault: BackupSecretVault?,
    ): RemoteSourceEntity {
        val cleanParams = (record.params as? RemoteSourceParams.WebDav)?.copy(customHeaders = "") ?: record.params
        val plainPassword = if (record.isAnonymous) "" else vault?.remotePasswords?.get(record.id).orEmpty()
        val plainHeaders = vault?.remoteCustomHeaders?.get(record.id).orEmpty()
        return RemoteSourceEntity(
            id = record.id,
            type = record.type.name,
            name = record.name,
            host = record.host,
            port = record.port,
            paramsJson = RemoteSourceParamsCodec.encode(cleanParams),
            username = record.username,
            passwordCipher = if (plainPassword.isEmpty()) "" else cipher.encrypt(plainPassword),
            isAnonymous = record.isAnonymous,
            customHeaders = cipher.encryptPrefixed(plainHeaders),
            createdAtEpochMs = record.createdAtEpochMs,
        )
    }

    private fun toHistoryEntity(
        record: BackupPlaybackHistoryRecord,
        vault: BackupSecretVault?,
    ): PlaybackHistoryEntity {
        val plainHeaders = vault?.historyHttpHeaders?.get(record.uriString).orEmpty()
        val subsRaw = record.externalSubtitles
            .map { PersistedExternalSubtitle(fileName = it.fileName, title = it.title) }
            .let(PersistedExternalSubtitle::serialize)
            .takeIf { it.isNotEmpty() }
        return PlaybackHistoryEntity(
            uriString = record.uriString,
            positionMs = record.positionMs,
            durationMs = record.durationMs,
            updatedAt = record.updatedAt,
            title = record.title,
            videoWidth = record.videoWidth,
            videoHeight = record.videoHeight,
            isHdr = record.isHdr,
            subtitleDelaySec = record.subtitleDelaySec,
            audioDelaySec = record.audioDelaySec,
            audioTrackId = record.audioTrackId,
            subtitleTrackId = record.subtitleTrackId,
            secondarySubtitleTrackId = record.secondarySubtitleTrackId,
            externalSubtitlesRaw = subsRaw,
            httpHeadersRaw = cipher.encryptPrefixed(plainHeaders),
        )
    }

    /**
     * Topologically orders favorite tree nodes parent-before-child and promotes any orphan node
     * (whose `parentId` is absent or cyclical) to root so Room foreign-key constraints never fail.
     */
    internal fun orderFavoritesParentFirst(
        records: List<BackupFavoriteNodeRecord>,
    ): List<FavoriteNodeEntity> {
        if (records.isEmpty()) return emptyList()
        val byId = records.associateBy { it.id }
        val childrenByParent = LinkedHashMap<String?, MutableList<BackupFavoriteNodeRecord>>()
        for (record in records) {
            val validParentId = record.parentId?.takeIf { it != record.id && it in byId }
            childrenByParent.getOrPut(validParentId) { mutableListOf() }.add(record)
        }

        val ordered = ArrayList<FavoriteNodeEntity>(records.size)
        val visited = HashSet<String>(records.size)
        val queue = ArrayDeque<BackupFavoriteNodeRecord>()
        childrenByParent[null]?.forEach(queue::addLast)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current.id)) continue
            val safeParent = current.parentId?.takeIf { it in visited }
            ordered += FavoriteNodeEntity(
                id = current.id,
                parentId = safeParent,
                isFolder = current.isFolder,
                title = current.title,
                targetUri = current.targetUri,
                createdAtEpochMs = current.createdAtEpochMs,
            )
            childrenByParent[current.id]?.forEach(queue::addLast)
        }

        // Promote any remaining disconnected/cyclic nodes to root so no user item is lost.
        for (record in records) {
            if (visited.add(record.id)) {
                ordered += FavoriteNodeEntity(
                    id = record.id,
                    parentId = null,
                    isFolder = record.isFolder,
                    title = record.title,
                    targetUri = record.targetUri,
                    createdAtEpochMs = record.createdAtEpochMs,
                )
            }
        }
        return ordered
    }
}
