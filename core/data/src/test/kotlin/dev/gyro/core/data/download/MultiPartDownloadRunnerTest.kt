package dev.gyro.core.data.download

import java.io.File
import java.util.Collections
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MultiPartDownloadRunnerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun splitRanges_coversEveryByteExactly() {
        val ranges = MultiPartDownloadRunner.splitRanges(totalBytes = 103L, partCount = 4)
        assertEquals(listOf(0L to 26L, 26L to 26L, 52L to 26L, 78L to 25L), ranges)
        assertEquals(103L, ranges.sumOf { it.second })
    }

    @Test
    fun downloadAndMerge_downloadsInParallelAndMergesExactBytes() = runBlocking {
        val taskDir = tempFolder.newFolder("task_full")
        val targetPart = File(taskDir, "video.mp4.part")
        val payload = ByteArray(10_000) { (it * 31 % 251).toByte() }
        val recorded = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
        val reader = object : DownloadRangeReader {
            override suspend fun snapshot() = RangeReaderSnapshot(
                totalBytes = payload.size.toLong(),
                version = "etag-1",
                supportsRanges = true,
            )

            override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
                recorded += offset to length
                emit(payload.copyOfRange(offset.toInt(), (offset + length).toInt()))
            }
        }

        val progress = Collections.synchronizedList(mutableListOf<Long>())
        MultiPartDownloadRunner.downloadAndMerge(
            taskDir = taskDir,
            targetPartFile = targetPart,
            totalBytes = payload.size.toLong(),
            version = "etag-1",
            reader = reader,
            partCount = 4,
            onProgress = { progress += it },
        )

        assertEquals(4, recorded.size)
        assertFalse(MultiPartDownloadRunner.hasChunks(taskDir))
        assertArrayEquals(payload, targetPart.readBytes())
        assertEquals(payload.size.toLong(), progress.last())
    }

    @Test
    fun downloadAndMerge_resumesExistingPartialChunks() = runBlocking {
        val taskDir = tempFolder.newFolder("task_resume")
        val targetPart = File(taskDir, "video.mp4.part")
        val payload = ByteArray(4_000) { (it % 251).toByte() }
        val chunksDir = MultiPartDownloadRunner.chunksDir(taskDir).apply { mkdirs() }
        File(chunksDir, "meta.txt").writeText("${payload.size}\netag-1\n4")
        // Seed part 0 fully and part 1 halfway.
        File(chunksDir, "part_0.bin").writeBytes(payload.copyOfRange(0, 1_000))
        File(chunksDir, "part_1.bin").writeBytes(payload.copyOfRange(1_000, 1_500))

        val requested = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
        val reader = object : DownloadRangeReader {
            override suspend fun snapshot() = RangeReaderSnapshot(
                totalBytes = payload.size.toLong(),
                version = "etag-1",
                supportsRanges = true,
            )

            override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
                requested += offset to length
                emit(payload.copyOfRange(offset.toInt(), (offset + length).toInt()))
            }
        }

        assertTrue(MultiPartDownloadRunner.hasMatchingChunks(taskDir, payload.size.toLong(), "etag-1"))
        assertEquals(1_500L, MultiPartDownloadRunner.measureDownloadedBytes(taskDir))

        MultiPartDownloadRunner.downloadAndMerge(
            taskDir = taskDir,
            targetPartFile = targetPart,
            totalBytes = payload.size.toLong(),
            version = "etag-1",
            reader = reader,
            partCount = 4,
            onProgress = { },
        )

        val sorted = requested.sortedBy { it.first }
        assertEquals(listOf(1_500L to 500L, 2_000L to 1_000L, 3_000L to 1_000L), sorted)
        assertArrayEquals(payload, targetPart.readBytes())
    }
}
