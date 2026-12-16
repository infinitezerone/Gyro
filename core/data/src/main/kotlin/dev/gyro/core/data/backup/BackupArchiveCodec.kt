package dev.gyro.core.data.backup

import dev.gyro.core.model.BACKUP_SCHEMA_VERSION
import dev.gyro.core.model.BackupInvalidArchiveException
import dev.gyro.core.model.BackupManifest
import dev.gyro.core.model.BackupPayload
import dev.gyro.core.model.BackupSecretVault
import dev.gyro.core.model.BackupUnsupportedSchemaException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal data class BackupArchiveBundle(
    val manifest: BackupManifest,
    val payload: BackupPayload,
    val encryptedVault: ByteArray?,
    val shaders: Map<String, ByteArray>,
    val fonts: Map<String, ByteArray>,
    val externalSubtitles: Map<String, ByteArray>,
)

/**
 * Deterministic ZIP codec for `.gyrobackup` archives with strict Zip-Slip and size bounds.
 */
internal object BackupArchiveCodec {

    private const val ENTRY_MANIFEST = "manifest.json"
    private const val ENTRY_PAYLOAD = "payload.json"
    private const val ENTRY_SECRETS = "secrets.enc"
    private const val DIR_SHADERS = "shaders/"
    private const val DIR_FONTS = "fonts/"
    private const val DIR_EXTERNAL_SUBTITLES = "external_subtitles/"

    private const val MAX_JSON_ENTRY_BYTES = 8L * 1024L * 1024L
    private const val MAX_BINARY_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_ARCHIVE_UNCOMPRESSED_BYTES = 128L * 1024L * 1024L

    val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(bundle: BackupArchiveBundle): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            writeEntry(zip, ENTRY_MANIFEST, json.encodeToString(BackupManifest.serializer(), bundle.manifest).toByteArray(Charsets.UTF_8))
            writeEntry(zip, ENTRY_PAYLOAD, json.encodeToString(BackupPayload.serializer(), bundle.payload).toByteArray(Charsets.UTF_8))
            bundle.encryptedVault?.let { vault ->
                writeEntry(zip, ENTRY_SECRETS, vault)
            }
            writeDirectoryEntries(zip, DIR_SHADERS, bundle.shaders)
            writeDirectoryEntries(zip, DIR_FONTS, bundle.fonts)
            writeDirectoryEntries(zip, DIR_EXTERNAL_SUBTITLES, bundle.externalSubtitles)
        }
        return out.toByteArray()
    }

    fun inspectManifest(archiveBytes: ByteArray): BackupManifest {
        ByteArrayInputStream(archiveBytes).use { input ->
            return inspectManifest(input)
        }
    }

    fun inspectManifest(input: InputStream): BackupManifest {
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name == ENTRY_MANIFEST) {
                    val bytes = readBoundedEntry(zip, MAX_JSON_ENTRY_BYTES, ENTRY_MANIFEST)
                    return decodeManifest(bytes)
                }
                zip.closeEntry()
            }
        }
        throw BackupInvalidArchiveException("Missing $ENTRY_MANIFEST in backup archive")
    }

    fun decode(archiveBytes: ByteArray): BackupArchiveBundle {
        var manifestBytes: ByteArray? = null
        var payloadBytes: ByteArray? = null
        var secretsBytes: ByteArray? = null
        val shaders = linkedMapOf<String, ByteArray>()
        val fonts = linkedMapOf<String, ByteArray>()
        val externalSubtitles = linkedMapOf<String, ByteArray>()
        var totalBytes = 0L

        ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    val limit = if (entry.name == ENTRY_MANIFEST || entry.name == ENTRY_PAYLOAD) {
                        MAX_JSON_ENTRY_BYTES
                    } else {
                        MAX_BINARY_ENTRY_BYTES
                    }
                    val bytes = readBoundedEntry(zip, limit, entry.name)
                    totalBytes += bytes.size
                    if (totalBytes > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                        throw BackupInvalidArchiveException("Backup archive exceeds maximum uncompressed size")
                    }
                    routeEntry(
                        name = entry.name,
                        bytes = bytes,
                        onManifest = { manifestBytes = it },
                        onPayload = { payloadBytes = it },
                        onSecrets = { secretsBytes = it },
                        shaders = shaders,
                        fonts = fonts,
                        externalSubtitles = externalSubtitles,
                    )
                }
                zip.closeEntry()
            }
        }

        val manifest = decodeManifest(
            manifestBytes ?: throw BackupInvalidArchiveException("Missing $ENTRY_MANIFEST"),
        )
        val payload = decodePayload(
            payloadBytes ?: throw BackupInvalidArchiveException("Missing $ENTRY_PAYLOAD"),
        )
        return BackupArchiveBundle(
            manifest = manifest,
            payload = payload,
            encryptedVault = secretsBytes,
            shaders = shaders,
            fonts = fonts,
            externalSubtitles = externalSubtitles,
        )
    }

    fun encodeVault(vault: BackupSecretVault, passphrase: String): ByteArray {
        val raw = json.encodeToString(BackupSecretVault.serializer(), vault).toByteArray(Charsets.UTF_8)
        return BackupPassphraseCipher.encrypt(raw, passphrase)
    }

    fun decodeVault(blob: ByteArray, passphrase: String): BackupSecretVault {
        val plain = BackupPassphraseCipher.decrypt(blob, passphrase)
        return try {
            json.decodeFromString(BackupSecretVault.serializer(), plain.toString(Charsets.UTF_8))
        } catch (err: SerializationException) {
            throw BackupInvalidArchiveException("Corrupted backup secret vault JSON", err)
        }
    }

    private fun routeEntry(
        name: String,
        bytes: ByteArray,
        onManifest: (ByteArray) -> Unit,
        onPayload: (ByteArray) -> Unit,
        onSecrets: (ByteArray) -> Unit,
        shaders: MutableMap<String, ByteArray>,
        fonts: MutableMap<String, ByteArray>,
        externalSubtitles: MutableMap<String, ByteArray>,
    ) {
        when {
            name == ENTRY_MANIFEST -> onManifest(bytes)
            name == ENTRY_PAYLOAD -> onPayload(bytes)
            name == ENTRY_SECRETS -> onSecrets(bytes)
            name.startsWith(DIR_SHADERS) -> {
                validateFlatFileName(name.removePrefix(DIR_SHADERS))?.let { shaders[it] = bytes }
            }
            name.startsWith(DIR_FONTS) -> {
                validateFlatFileName(name.removePrefix(DIR_FONTS))?.let { fonts[it] = bytes }
            }
            name.startsWith(DIR_EXTERNAL_SUBTITLES) -> {
                validateFlatFileName(name.removePrefix(DIR_EXTERNAL_SUBTITLES))?.let { externalSubtitles[it] = bytes }
            }
        }
    }

    private fun decodeManifest(bytes: ByteArray): BackupManifest {
        val manifest = try {
            json.decodeFromString(BackupManifest.serializer(), bytes.toString(Charsets.UTF_8))
        } catch (err: SerializationException) {
            throw BackupInvalidArchiveException("Invalid $ENTRY_MANIFEST", err)
        }
        if (manifest.schemaVersion !in 1..BACKUP_SCHEMA_VERSION) {
            throw BackupUnsupportedSchemaException(manifest.schemaVersion)
        }
        return manifest
    }

    private fun decodePayload(bytes: ByteArray): BackupPayload = try {
        json.decodeFromString(BackupPayload.serializer(), bytes.toString(Charsets.UTF_8))
    } catch (err: SerializationException) {
        throw BackupInvalidArchiveException("Invalid $ENTRY_PAYLOAD", err)
    }

    private fun writeDirectoryEntries(
        zip: ZipOutputStream,
        dirPrefix: String,
        files: Map<String, ByteArray>,
    ) {
        for (fileName in files.keys.sorted()) {
            val safeName = validateFlatFileName(fileName) ?: continue
            val content = files[fileName] ?: continue
            writeEntry(zip, "$dirPrefix$safeName", content)
        }
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, data: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
    }

    private fun readBoundedEntry(zip: ZipInputStream, maxBytes: Long, entryName: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = zip.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw BackupInvalidArchiveException("Backup entry $entryName exceeds $maxBytes bytes")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    internal fun validateFlatFileName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..")) return null
        if (trimmed == "." || trimmed.any { it.code < 0x20 }) return null
        return trimmed
    }
}
