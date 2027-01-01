package dev.gyro.core.data.repository

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

private const val DEFAULT_COPY_BUFFER_SIZE = 32 * 1024
private const val TAR_BUFFER_SIZE = 256 * 1024
private const val MIN_VALID_GGUF_BYTES = 1L * 1024 * 1024

internal fun extractAiSubtitleTarBz2(
    archiveFile: File,
    destDir: File,
    progress: (Long, Long) -> Boolean = { _, _ -> true },
) {
    val canonicalDest = destDir.canonicalFile
    val total = archiveFile.length()
    var readBytes = 0L
    FileInputStream(archiveFile).use { fis ->
        val counted = object : FilterInputStream(fis) {
            private fun counted(n: Int): Int {
                if (n > 0) readBytes += n
                return n
            }

            override fun read(): Int {
                val value = super.read()
                if (value >= 0) counted(1)
                return value
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int =
                counted(`in`.read(b, off, len))
        }
        BufferedInputStream(counted, TAR_BUFFER_SIZE).use { bis ->
            BZip2CompressorInputStream(bis).use { bzIn ->
                TarArchiveInputStream(bzIn).use { tarIn ->
                    extractTarEntries(tarIn, canonicalDest) {
                        if (!progress(readBytes.coerceAtMost(total), total)) {
                            throw CancellationException("Extraction cancelled")
                        }
                    }
                }
            }
        }
    }
}

private fun extractTarEntries(
    tarIn: TarArchiveInputStream,
    canonicalDest: File,
    checkProgress: () -> Unit,
) {
    var entry = tarIn.nextEntry
    while (entry != null) {
        val outFile = File(canonicalDest, entry.name).canonicalFile
        val destPrefix = canonicalDest.path + File.separator
        if (outFile.path != canonicalDest.path && !outFile.path.startsWith(destPrefix)) {
            throw IOException("Blocked tar path traversal entry: ${entry.name}")
        }
        if (entry.isDirectory) {
            outFile.mkdirs()
        } else {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { out ->
                val buffer = ByteArray(TAR_BUFFER_SIZE)
                while (true) {
                    checkProgress()
                    val n = tarIn.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
        entry = tarIn.nextEntry
    }
}

internal fun copyStreamToModelFile(
    input: InputStream,
    outFile: File,
    checkCancelled: () -> Unit = {},
) {
    FileOutputStream(outFile).use { out ->
        val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
        var read = input.read(buffer)
        while (read >= 0) {
            checkCancelled()
            out.write(buffer, 0, read)
            read = input.read(buffer)
        }
    }
}

internal fun flattenSingleRootDirIfNeeded(dir: File) {
    val children = dir.listFiles()?.toList().orEmpty()
    if (children.size != 1) return
    val singleChild = children.first()
    if (!singleChild.isDirectory) return
    val nested = singleChild.listFiles()?.toList().orEmpty()
    for (item in nested) {
        val target = File(dir, item.name)
        if (!item.renameTo(target)) {
            item.copyRecursively(target, overwrite = true)
            item.deleteRecursively()
        }
    }
    singleChild.deleteRecursively()
}

internal fun hasAsrModelFiles(dir: File): Boolean =
    dir.walkTopDown().any {
        it.isFile && (it.name.endsWith(".onnx") || it.name.endsWith(".ort") || it.name == "tokens.txt")
    }

internal fun dirSizeBytes(dir: File): Long =
    dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

internal fun isValidGgufModelFile(file: File): Boolean {
    if (!file.isFile || file.length() < MIN_VALID_GGUF_BYTES) return false
    return runCatching {
        FileInputStream(file).use { input ->
            val magic = ByteArray(4)
            input.read(magic) == 4 &&
                magic[0] == 'G'.code.toByte() &&
                magic[1] == 'G'.code.toByte() &&
                magic[2] == 'U'.code.toByte() &&
                magic[3] == 'F'.code.toByte()
        }
    }.getOrDefault(false)
}
