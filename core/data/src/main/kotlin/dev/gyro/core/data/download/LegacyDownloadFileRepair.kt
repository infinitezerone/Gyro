package dev.gyro.core.data.download

import dev.gyro.core.data.repository.hasVideoExtension
import dev.gyro.core.data.repository.inferVideoExtension
import dev.gyro.core.data.repository.isMeaningfulDisplayName
import dev.gyro.core.database.dao.DownloadTaskDao
import java.io.File

/**
 * One-time migration repairs for completed downloads written by older app versions:
 * - Backfills container extensions for extensionless video files using header sniffing.
 * - Rewrites legacy `.seg` HLS segment references to standard extensions accepted by FFmpeg.
 */
internal suspend fun repairCompletedDownloadFiles(
    dao: DownloadTaskDao,
    nowEpochMs: Long,
) {
    for (task in dao.getCompleted()) {
        val localPath = task.localPath ?: continue
        var file = File(localPath)
        if (!file.isFile) continue
        if (file.name.endsWith(".m3u8", ignoreCase = true)) {
            repairLegacyHlsSegmentExtensions(file.parentFile ?: continue)
            continue
        }
        if (!hasVideoExtension(file.name)) {
            val extension = inferVideoExtension(file) ?: continue
            val renamed = File(file.parentFile, "${file.name}.$extension")
            if (renamed.exists() || !file.renameTo(renamed)) continue
            file = renamed
        }
        val displayName = task.displayName?.takeIf { isMeaningfulDisplayName(it) } ?: file.name
        if (file.absolutePath != localPath || displayName != task.displayName) {
            dao.updateCompletedFile(
                id = task.id,
                localPath = file.absolutePath,
                displayName = displayName,
                now = nowEpochMs,
            )
        }
    }
}

private fun repairLegacyHlsSegmentExtensions(taskDir: File) {
    val hlsDir = File(taskDir, HlsDownloadEngine.HLS_DIR)
    if (!hlsDir.isDirectory) return
    val manifests = listOf("video.m3u8", "audio.m3u8", "subs.m3u8")
    for (manifestName in manifests) {
        val manifest = File(taskDir, manifestName)
        if (!manifest.isFile) continue
        val text = runCatching { manifest.readText(Charsets.UTF_8) }.getOrNull() ?: continue
        if (!text.contains(".seg")) continue
        val targetExt = when {
            manifestName.startsWith("subs") -> "vtt"
            text.contains("#EXT-X-MAP:") -> "m4s"
            else -> "ts"
        }
        val updated = buildString(text.length) {
            for (line in text.lines()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("${HlsDownloadEngine.HLS_DIR}/") && trimmed.endsWith(".seg")) {
                    val oldFile = File(taskDir, trimmed)
                    val newRel = trimmed.removeSuffix(".seg") + ".$targetExt"
                    val newFile = File(taskDir, newRel)
                    if (oldFile.isFile && !newFile.exists()) {
                        oldFile.renameTo(newFile)
                    }
                    appendLine(if (newFile.isFile) newRel else line)
                } else {
                    appendLine(line)
                }
            }
        }.trimEnd() + "\n"
        runCatching { manifest.writeText(updated, Charsets.UTF_8) }
    }
}
