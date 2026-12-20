package dev.gyro.core.data.backup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.model.CUSTOM_SHADERS_DIR_NAME
import dev.gyro.core.model.EXTERNAL_SUBTITLES_DIR_NAME
import dev.gyro.core.model.SUBTITLE_FONTS_DIR_NAME
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

internal data class FileBackupSnapshot(
    val mpvConf: String?,
    val shaders: Map<String, ByteArray>,
    val fonts: Map<String, ByteArray>,
    val externalSubtitles: Map<String, ByteArray>,
)

/**
 * Reads and restores file-backed user customization under `filesDir`:
 * `mpv.conf`, custom GLSL shaders, subtitle fonts, and referenced external subtitles.
 */
@Singleton
class BackupFileStore private constructor(
    private val filesDir: File,
    private val mpvConfigRepository: MpvConfigRepository,
    private val subtitleFontRepository: SubtitleFontRepository,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        mpvConfigRepository: MpvConfigRepository,
        subtitleFontRepository: SubtitleFontRepository,
    ) : this(
        filesDir = context.filesDir,
        mpvConfigRepository = mpvConfigRepository,
        subtitleFontRepository = subtitleFontRepository,
    )

    internal constructor(
        filesDir: File,
        mpvConfigRepository: MpvConfigRepository,
        subtitleFontRepository: SubtitleFontRepository,
        @Suppress("UNUSED_PARAMETER") forTest: Boolean = true,
    ) : this(
        filesDir = filesDir,
        mpvConfigRepository = mpvConfigRepository,
        subtitleFontRepository = subtitleFontRepository,
    )

    internal suspend fun readSnapshot(
        includeFonts: Boolean,
        referencedSubtitleFiles: Set<String>,
    ): FileBackupSnapshot {
        val mpvFile = File(filesDir, MPV_CONF_FILE_NAME)
        val mpvConf = if (mpvFile.isFile) {
            runCatching { mpvFile.readText(Charsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        val shaders = readDirectoryFiles(File(filesDir, CUSTOM_SHADERS_DIR_NAME))
        val fonts = if (includeFonts) readDirectoryFiles(File(filesDir, SUBTITLE_FONTS_DIR_NAME)) else emptyMap()
        val externalSubtitles = readDirectoryFiles(
            dir = File(filesDir, EXTERNAL_SUBTITLES_DIR_NAME),
            allowedNames = referencedSubtitleFiles,
        )
        return FileBackupSnapshot(
            mpvConf = mpvConf,
            shaders = shaders,
            fonts = fonts,
            externalSubtitles = externalSubtitles,
        )
    }

    suspend fun restore(
        mpvConf: String?,
        shaders: Map<String, ByteArray>,
        fonts: Map<String, ByteArray>,
        externalSubtitles: Map<String, ByteArray>,
        replaceShaders: Boolean,
        replaceExternalSubtitles: Boolean,
    ) {
        if (mpvConf != null) {
            mpvConfigRepository.saveConfig(mpvConf)
        }
        if (replaceShaders || shaders.isNotEmpty()) {
            replaceDirectoryFiles(File(filesDir, CUSTOM_SHADERS_DIR_NAME), shaders)
        }
        if (fonts.isNotEmpty()) {
            writeDirectoryFiles(File(filesDir, SUBTITLE_FONTS_DIR_NAME), fonts)
            subtitleFontRepository.refresh()
        }
        if (replaceExternalSubtitles || externalSubtitles.isNotEmpty()) {
            replaceDirectoryFiles(File(filesDir, EXTERNAL_SUBTITLES_DIR_NAME), externalSubtitles)
        }
    }

    private fun readDirectoryFiles(
        dir: File,
        allowedNames: Set<String>? = null,
    ): Map<String, ByteArray> {
        if (!dir.isDirectory) return emptyMap()
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty().sortedBy { it.name }
        val result = linkedMapOf<String, ByteArray>()
        for (file in files) {
            if (allowedNames != null && file.name !in allowedNames) continue
            val safeName = BackupArchiveCodec.validateFlatFileName(file.name) ?: continue
            runCatching { file.readBytes() }.getOrNull()?.let { result[safeName] = it }
        }
        return result
    }

    private fun replaceDirectoryFiles(dir: File, files: Map<String, ByteArray>) {
        if (dir.isDirectory) {
            dir.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
        }
        if (files.isNotEmpty()) {
            writeDirectoryFiles(dir, files)
        }
    }

    private fun writeDirectoryFiles(dir: File, files: Map<String, ByteArray>) {
        if (!dir.exists() && !dir.mkdirs()) return
        for ((name, bytes) in files) {
            val safeName = BackupArchiveCodec.validateFlatFileName(name) ?: continue
            val target = File(dir, safeName)
            val tmp = File(dir, "$safeName.tmp")
            try {
                FileOutputStream(tmp).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                }
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    private companion object {
        const val MPV_CONF_FILE_NAME = "mpv.conf"
    }
}
