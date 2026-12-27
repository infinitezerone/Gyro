package dev.gyro.core.data.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Splits large Range-capable HTTP file downloads into parallel contiguous part files under
 * `<taskDir>/.chunks/`. Each part file is strictly an append-only prefix of its assigned byte
 * range, so pausing or killing the process leaves zero corrupt gaps and resumes cleanly.
 */
internal object MultiPartDownloadRunner {

    const val DEFAULT_MIN_BYTES = 16L * 1024L * 1024L
    const val DEFAULT_PART_COUNT = 4
    private const val CHUNKS_DIR_NAME = ".chunks"
    private const val META_FILE_NAME = "meta.txt"
    private const val MERGE_BUFFER_BYTES = 128 * 1024

    private data class ChunkMeta(
        val totalBytes: Long,
        val version: String,
        val partCount: Int,
    )

    fun chunksDir(taskDir: File): File = File(taskDir, CHUNKS_DIR_NAME)

    fun hasChunks(taskDir: File): Boolean = File(chunksDir(taskDir), META_FILE_NAME).isFile

    fun clearChunks(taskDir: File) {
        val dir = chunksDir(taskDir)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun measureDownloadedBytes(taskDir: File): Long {
        val dir = chunksDir(taskDir)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.startsWith("part_") && it.name.endsWith(".bin") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun hasMatchingChunks(taskDir: File, totalBytes: Long, version: String?): Boolean {
        val meta = readMeta(chunksDir(taskDir)) ?: return false
        if (meta.totalBytes != totalBytes || meta.totalBytes <= 0L || meta.partCount <= 1) return false
        val currentVersion = version.orEmpty()
        return if (meta.version.isNotEmpty() && currentVersion.isNotEmpty()) {
            meta.version == currentVersion
        } else {
            true
        }
    }

    suspend fun downloadAndMerge(
        taskDir: File,
        targetPartFile: File,
        totalBytes: Long,
        version: String?,
        reader: DownloadRangeReader,
        partCount: Int = DEFAULT_PART_COUNT,
        rateLimiter: DownloadRateLimiter? = null,
        onProgress: suspend (Long) -> Unit,
    ) {
        val dir = chunksDir(taskDir).apply { mkdirs() }
        val normalizedVersion = version.orEmpty()
        val existingMeta = readMeta(dir)
        val effectiveParts = if (existingMeta != null && matchesMeta(existingMeta, totalBytes, normalizedVersion)) {
            existingMeta.partCount
        } else {
            dir.deleteRecursively()
            dir.mkdirs()
            writeMeta(dir, ChunkMeta(totalBytes, normalizedVersion, partCount))
            partCount
        }

        val ranges = splitRanges(totalBytes, effectiveParts)
        val partFiles = ranges.indices.map { idx -> File(dir, "part_$idx.bin") }
        val totalDownloaded = AtomicLong(partFiles.sumOf { if (it.isFile) it.length() else 0L })
        val progressMutex = Mutex()
        onProgress(totalDownloaded.get())

        coroutineScope {
            ranges.mapIndexed { idx, (start, length) ->
                async {
                    val file = partFiles[idx]
                    var attempt = 0
                    while (true) {
                        var existing = if (file.isFile) file.length() else 0L
                        if (existing > length) {
                            file.delete()
                            totalDownloaded.addAndGet(-existing)
                            existing = 0L
                        }
                        if (existing == length) return@async
                        val remaining = length - existing
                        try {
                            FileOutputStream(file, existing > 0L).use { out ->
                                reader.readBounded(start + existing, remaining).collect { chunk ->
                                    currentCoroutineContext().ensureActive()
                                    rateLimiter?.acquire(chunk.size)
                                    out.write(chunk)
                                    val updated = totalDownloaded.addAndGet(chunk.size.toLong())
                                    if (progressMutex.tryLock()) {
                                        try {
                                            onProgress(updated)
                                        } finally {
                                            progressMutex.unlock()
                                        }
                                    }
                                }
                                out.fd.sync()
                            }
                            if (file.length() != length) {
                                throw IOException("Incomplete chunk $idx: expected $length bytes, got ${file.length()}")
                            }
                            return@async
                        } catch (t: Throwable) {
                            if (attempt >= DownloadRetryPolicy.MAX_RETRIES || !DownloadRetryPolicy.isRetryable(t)) {
                                throw t
                            }
                            attempt++
                            delay(DownloadRetryPolicy.backoffMs(attempt))
                        }
                    }
                }
            }.awaitAll()
        }

        mergeParts(partFiles, targetPartFile, totalBytes)
        dir.deleteRecursively()
        onProgress(totalBytes)
    }

    internal fun splitRanges(totalBytes: Long, partCount: Int): List<Pair<Long, Long>> {
        val count = partCount.coerceAtLeast(1)
        val base = totalBytes / count
        val remainder = totalBytes % count
        var offset = 0L
        return List(count) { idx ->
            val len = base + if (idx < remainder) 1L else 0L
            val pair = offset to len
            offset += len
            pair
        }.filter { it.second > 0L }
    }

    private suspend fun mergeParts(partFiles: List<File>, targetPartFile: File, expectedTotal: Long) {
        val buffer = ByteArray(MERGE_BUFFER_BYTES)
        FileOutputStream(targetPartFile, false).use { out ->
            for (part in partFiles) {
                if (!part.isFile) throw IOException("Missing download chunk: ${part.name}")
                part.inputStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
            out.fd.sync()
        }
        val actual = targetPartFile.length()
        if (actual != expectedTotal) {
            throw IOException("Merged file size mismatch: expected $expectedTotal bytes, got $actual")
        }
    }

    private fun matchesMeta(meta: ChunkMeta, totalBytes: Long, version: String): Boolean {
        if (meta.totalBytes != totalBytes) return false
        return meta.version.isEmpty() || version.isEmpty() || meta.version == version
    }

    private fun readMeta(dir: File): ChunkMeta? {
        val file = File(dir, META_FILE_NAME)
        if (!file.isFile) return null
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrNull() ?: return null
        if (lines.size < 3) return null
        val total = lines[0].toLongOrNull() ?: return null
        val version = lines[1]
        val parts = lines[2].toIntOrNull() ?: return null
        return ChunkMeta(totalBytes = total, version = version, partCount = parts)
    }

    private fun writeMeta(dir: File, meta: ChunkMeta) {
        File(dir, META_FILE_NAME).writeText(
            "${meta.totalBytes}\n${meta.version}\n${meta.partCount}",
            Charsets.UTF_8,
        )
    }
}
