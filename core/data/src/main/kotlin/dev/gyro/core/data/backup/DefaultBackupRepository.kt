package dev.gyro.core.data.backup

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.BackupRepository
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.BACKUP_FILE_EXTENSION
import dev.gyro.core.model.BACKUP_SCHEMA_VERSION
import dev.gyro.core.model.BackupExportOptions
import dev.gyro.core.model.BackupInspection
import dev.gyro.core.model.BackupInvalidArchiveException
import dev.gyro.core.model.BackupManifest
import dev.gyro.core.model.BackupPassphraseRequiredException
import dev.gyro.core.model.BackupPayload
import dev.gyro.core.model.BackupRestoreSummary
import dev.gyro.core.model.BackupSecretVault
import dev.gyro.core.model.BackupWebDavEntry
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.UserSettings
import dev.gyro.core.network.webdav.WebDavClient
import dev.gyro.core.network.webdav.WebDavClientFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Singleton
class DefaultBackupRepository private constructor(
    private val context: Context?,
    private val settingsRepository: SettingsRepository,
    private val remoteSourceRepository: RemoteSourceRepository,
    private val webDavClientFactory: WebDavClientFactory,
    private val webDavClient: WebDavClient,
    private val databaseStore: BackupDatabaseStore,
    private val fileStore: BackupFileStore,
    private val engineCoreInfoProvider: EngineCoreInfoProvider,
    private val ioDispatcher: CoroutineDispatcher,
    @Suppress("UNUSED_PARAMETER") dummy: Boolean,
) : BackupRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsRepository: SettingsRepository,
        remoteSourceRepository: RemoteSourceRepository,
        webDavClientFactory: WebDavClientFactory,
        webDavClient: WebDavClient,
        databaseStore: BackupDatabaseStore,
        fileStore: BackupFileStore,
        engineCoreInfoProvider: EngineCoreInfoProvider,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = context,
        settingsRepository = settingsRepository,
        remoteSourceRepository = remoteSourceRepository,
        webDavClientFactory = webDavClientFactory,
        webDavClient = webDavClient,
        databaseStore = databaseStore,
        fileStore = fileStore,
        engineCoreInfoProvider = engineCoreInfoProvider,
        ioDispatcher = ioDispatcher,
        dummy = false,
    )

    internal constructor(
        settingsRepository: SettingsRepository,
        remoteSourceRepository: RemoteSourceRepository,
        webDavClientFactory: WebDavClientFactory,
        webDavClient: WebDavClient,
        databaseStore: BackupDatabaseStore,
        fileStore: BackupFileStore,
        engineCoreInfoProvider: EngineCoreInfoProvider,
        ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = null,
        settingsRepository = settingsRepository,
        remoteSourceRepository = remoteSourceRepository,
        webDavClientFactory = webDavClientFactory,
        webDavClient = webDavClient,
        databaseStore = databaseStore,
        fileStore = fileStore,
        engineCoreInfoProvider = engineCoreInfoProvider,
        ioDispatcher = ioDispatcher,
        dummy = true,
    )

    override suspend fun exportToUri(
        uri: Uri,
        options: BackupExportOptions,
    ): Result<BackupManifest> = runBackupCatching {
        withContext(ioDispatcher) {
            val resolver = context?.contentResolver
                ?: throw IOException("ContentResolver is unavailable")
            val (archiveBytes, manifest) = createArchiveBytes(options)
            resolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(archiveBytes)
                out.flush()
            } ?: throw IOException("Unable to open output stream for $uri")
            manifest
        }
    }

    override suspend fun inspectUri(uri: Uri): Result<BackupInspection> = runBackupCatching {
        withContext(ioDispatcher) {
            val bytes = readUriBytes(uri)
            inspectBytes(bytes)
        }
    }

    override suspend fun restoreFromUri(
        uri: Uri,
        passphrase: String,
        skipSecrets: Boolean,
    ): Result<BackupRestoreSummary> = runBackupCatching {
        withContext(ioDispatcher) {
            val bytes = readUriBytes(uri)
            restoreBytes(bytes, passphrase = passphrase, skipSecrets = skipSecrets)
        }
    }

    override suspend fun listWebDavBackups(
        sourceId: String,
        remoteDirectory: String,
    ): Result<List<BackupWebDavEntry>> = runBackupCatching {
        withContext(ioDispatcher) {
            val source = requireWebDavSource(sourceId)
            val cleanDir = normalizeRemoteDir(remoteDirectory)
            val client = webDavClientFactory.create(source)
            val dirUrl = WebDavClient.buildUrl(
                host = source.host,
                port = source.port,
                useTls = source.useTls,
                basePath = source.basePath,
                subPath = cleanDir,
            )
            val entries = try {
                webDavClient.list(client, dirUrl)
            } catch (e: RemoteOperationException) {
                if (e.error == RemoteError.NotFound) return@withContext emptyList()
                throw e
            }
            entries
                .asSequence()
                .filter { !it.isDirectory && isBackupArchiveName(it.name) }
                .map { entry ->
                    BackupWebDavEntry(
                        name = entry.name,
                        path = joinRemotePath(cleanDir, entry.name),
                        sizeBytes = entry.sizeBytes,
                        lastModifiedMs = entry.lastModifiedMs,
                    )
                }
                .sortedWith(
                    compareByDescending<BackupWebDavEntry> { it.lastModifiedMs }
                        .thenByDescending { it.name },
                )
                .toList()
        }
    }

    override suspend fun uploadBackupToWebDav(
        sourceId: String,
        remoteDirectory: String,
        options: BackupExportOptions,
    ): Result<BackupWebDavEntry> = runBackupCatching {
        withContext(ioDispatcher) {
            val source = requireWebDavSource(sourceId)
            val cleanDir = normalizeRemoteDir(remoteDirectory)
            val client = webDavClientFactory.create(source)
            webDavClient.ensureDirectory(
                client = client,
                host = source.host,
                port = source.port,
                useTls = source.useTls,
                basePath = source.basePath,
                subPath = cleanDir,
            )

            val now = System.currentTimeMillis()
            val (archiveBytes, _) = createArchiveBytes(options, nowMs = now)
            val fileName = formatBackupFileName(now)
            val remotePath = joinRemotePath(cleanDir, fileName)
            val fileUrl = WebDavClient.buildUrl(
                host = source.host,
                port = source.port,
                useTls = source.useTls,
                basePath = source.basePath,
                subPath = remotePath,
            )
            webDavClient.put(client, fileUrl, archiveBytes)
            BackupWebDavEntry(
                name = fileName,
                path = remotePath,
                sizeBytes = archiveBytes.size.toLong(),
                lastModifiedMs = now,
            )
        }
    }

    override suspend fun inspectWebDavBackup(
        sourceId: String,
        remotePath: String,
    ): Result<BackupInspection> = runBackupCatching {
        withContext(ioDispatcher) {
            val bytes = downloadWebDavBytes(sourceId, remotePath)
            inspectBytes(bytes)
        }
    }

    override suspend fun restoreFromWebDav(
        sourceId: String,
        remotePath: String,
        passphrase: String,
        skipSecrets: Boolean,
    ): Result<BackupRestoreSummary> = runBackupCatching {
        withContext(ioDispatcher) {
            val bytes = downloadWebDavBytes(sourceId, remotePath)
            restoreBytes(bytes, passphrase = passphrase, skipSecrets = skipSecrets)
        }
    }

    internal suspend fun createArchiveBytes(
        options: BackupExportOptions = BackupExportOptions(),
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<ByteArray, BackupManifest> {
        val currentSettings = settingsRepository.settings.first()
        val dbSnapshot = databaseStore.readSnapshot()
        val referencedSubFiles = dbSnapshot.history
            .asSequence()
            .flatMap { it.externalSubtitles.asSequence() }
            .map { it.fileName }
            .toSet()
        val fileSnapshot = fileStore.readSnapshot(
            includeFonts = options.includeFonts,
            referencedSubtitleFiles = referencedSubFiles,
        )

        val (sanitizedSettings, onlineApiKeys, customOnlineApiKeys) = extractSettingsSecrets(currentSettings)
        val trimmedPassphrase = options.passphrase.trim()
        val encryptedVault = if (trimmedPassphrase.isNotEmpty()) {
            val vault = BackupSecretVault(
                remotePasswords = dbSnapshot.remotePasswords,
                remoteCustomHeaders = dbSnapshot.remoteCustomHeaders,
                historyHttpHeaders = dbSnapshot.historyHttpHeaders,
                onlineSubtitleApiKeys = onlineApiKeys,
                customOnlineSubtitleApiKeys = customOnlineApiKeys,
            )
            BackupArchiveCodec.encodeVault(vault, trimmedPassphrase)
        } else {
            null
        }

        val payload = BackupPayload(
            settings = sanitizedSettings,
            mpvConf = fileSnapshot.mpvConf,
            remoteSources = dbSnapshot.remoteSources,
            history = dbSnapshot.history,
            favorites = dbSnapshot.favorites,
            skipProfiles = dbSnapshot.skipProfiles,
        )
        val manifest = BackupManifest(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            createdAtEpochMs = nowMs,
            appVersionName = engineCoreInfoProvider.appVersionName,
            hasEncryptedSecrets = encryptedVault != null,
            historyCount = dbSnapshot.history.size,
            remoteSourceCount = dbSnapshot.remoteSources.size,
            favoriteCount = dbSnapshot.favorites.size,
            skipProfileCount = dbSnapshot.skipProfiles.size,
            shaderCount = fileSnapshot.shaders.size,
            fontCount = fileSnapshot.fonts.size,
            externalSubtitleCount = fileSnapshot.externalSubtitles.size,
        )
        val bytes = BackupArchiveCodec.encode(
            BackupArchiveBundle(
                manifest = manifest,
                payload = payload,
                encryptedVault = encryptedVault,
                shaders = fileSnapshot.shaders,
                fonts = fileSnapshot.fonts,
                externalSubtitles = fileSnapshot.externalSubtitles,
            ),
        )
        return bytes to manifest
    }

    internal fun inspectBytes(bytes: ByteArray): BackupInspection {
        val manifest = BackupArchiveCodec.inspectManifest(bytes)
        return BackupInspection(manifest = manifest)
    }

    internal suspend fun restoreBytes(
        bytes: ByteArray,
        passphrase: String = "",
        skipSecrets: Boolean = false,
    ): BackupRestoreSummary {
        val bundle = BackupArchiveCodec.decode(bytes)
        val trimmedPassphrase = passphrase.trim()
        var restoredSecrets = false
        var skippedSecrets = false

        val vault = if (bundle.encryptedVault != null) {
            if (trimmedPassphrase.isEmpty()) {
                if (!skipSecrets) throw BackupPassphraseRequiredException()
                skippedSecrets = true
                null
            } else {
                restoredSecrets = true
                BackupArchiveCodec.decodeVault(bundle.encryptedVault, trimmedPassphrase)
            }
        } else {
            null
        }

        val restoredSettings = mergeSettingsSecrets(bundle.payload.settings, vault)
        databaseStore.replaceAll(
            remoteSources = bundle.payload.remoteSources,
            history = bundle.payload.history,
            favorites = bundle.payload.favorites,
            skipProfiles = bundle.payload.skipProfiles,
            vault = vault,
        )
        settingsRepository.updateSettings { restoredSettings }
        fileStore.restore(
            mpvConf = bundle.payload.mpvConf,
            shaders = bundle.shaders,
            fonts = bundle.fonts,
            externalSubtitles = bundle.externalSubtitles,
            replaceShaders = true,
            replaceExternalSubtitles = true,
        )

        return BackupRestoreSummary(
            manifest = bundle.manifest,
            restoredSecrets = restoredSecrets,
            skippedSecretsDueToMissingPassphrase = skippedSecrets,
            restoredShaders = bundle.shaders.size,
            restoredFonts = bundle.fonts.size,
            restoredExternalSubtitles = bundle.externalSubtitles.size,
        )
    }

    private fun extractSettingsSecrets(
        settings: UserSettings,
    ): Triple<UserSettings, Map<String, String>, Map<String, String>> {
        val onlineKeys = linkedMapOf<String, String>()
        val cleanOnline = settings.onlineSubtitleSources.mapValues { (key, config) ->
            if (config.apiKey.isNotEmpty()) onlineKeys[key] = config.apiKey
            config.copy(apiKey = "")
        }
        val customKeys = linkedMapOf<String, String>()
        val cleanCustom = settings.customOnlineSubtitleSources.map { custom ->
            if (custom.apiKey.isNotEmpty()) customKeys[custom.id] = custom.apiKey
            custom.copy(apiKey = "")
        }
        val cleanSettings = settings.copy(
            hardwareDecodeWedgedOn = "",
            onlineSubtitleSources = cleanOnline,
            customOnlineSubtitleSources = cleanCustom,
        )
        return Triple(cleanSettings, onlineKeys, customKeys)
    }

    private fun mergeSettingsSecrets(
        settings: UserSettings,
        vault: BackupSecretVault?,
    ): UserSettings {
        val restoredOnline = settings.onlineSubtitleSources.mapValues { (key, config) ->
            val keyVal = vault?.onlineSubtitleApiKeys?.get(key).orEmpty()
            config.copy(apiKey = keyVal)
        }
        val restoredCustom = settings.customOnlineSubtitleSources.map { custom ->
            val keyVal = vault?.customOnlineSubtitleApiKeys?.get(custom.id).orEmpty()
            custom.copy(apiKey = keyVal)
        }
        return settings.copy(
            hardwareDecodeWedgedOn = "",
            onlineSubtitleSources = restoredOnline,
            customOnlineSubtitleSources = restoredCustom,
        )
    }

    private fun readUriBytes(uri: Uri): ByteArray {
        val resolver = context?.contentResolver
            ?: throw IOException("ContentResolver is unavailable")
        return resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > WebDavClient.DEFAULT_MAX_GET_BYTES) {
                    throw BackupInvalidArchiveException("Backup file exceeds maximum supported size")
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: throw IOException("Unable to open input stream for $uri")
    }

    private suspend fun requireWebDavSource(sourceId: String): RemoteSource {
        val source = remoteSourceRepository.getSource(sourceId)
            ?: throw RemoteOperationException(RemoteError.NotFound, "Remote source not found")
        if (source.type != RemoteSourceType.WEBDAV) {
            throw IllegalArgumentException("Selected remote source is not WebDAV")
        }
        return source
    }

    private suspend fun downloadWebDavBytes(sourceId: String, remotePath: String): ByteArray {
        val source = requireWebDavSource(sourceId)
        val client = webDavClientFactory.create(source)
        val fileUrl = WebDavClient.buildUrl(
            host = source.host,
            port = source.port,
            useTls = source.useTls,
            basePath = source.basePath,
            subPath = remotePath,
        )
        return webDavClient.get(client, fileUrl)
    }

    private fun normalizeRemoteDir(raw: String): String {
        val segments = raw.trim().split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        return if (segments.isEmpty()) {
            BackupRepository.DEFAULT_WEBDAV_BACKUP_DIR
        } else {
            "/${segments.joinToString("/")}"
        }
    }

    private fun joinRemotePath(dir: String, name: String): String =
        "${dir.trimEnd('/')}/$name"

    private fun isBackupArchiveName(name: String): Boolean =
        name.endsWith(".$BACKUP_FILE_EXTENSION", ignoreCase = true) ||
            name.endsWith(".zip", ignoreCase = true)

    private fun formatBackupFileName(timestampMs: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return "gyro-backup-${formatter.format(Date(timestampMs))}.$BACKUP_FILE_EXTENSION"
    }

    private inline fun <T> runBackupCatching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
}
