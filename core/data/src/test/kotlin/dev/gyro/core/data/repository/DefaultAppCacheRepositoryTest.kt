package dev.gyro.core.data.repository

import dev.gyro.core.data.storage.StorageBucketProvider
import dev.gyro.core.data.storage.clearDirectoryContents
import dev.gyro.core.data.storage.measureDirectoryUsage
import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAppCacheRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    private fun fakeDirBucketProvider(
        id: StorageBucketId,
        group: StorageBucketGroup,
        dir: File,
        clearable: Boolean = true,
        claimedSubdirs: Set<String> = emptySet(),
    ): StorageBucketProvider = object : StorageBucketProvider {
        override val id: StorageBucketId = id
        override val group: StorageBucketGroup = group
        override val clearable: Boolean = clearable
        override val claimedCacheSubdirs: Set<String> = claimedSubdirs

        override suspend fun measure(): StorageBucketUsage {
            val (bytes, count) = measureDirectoryUsage(dir)
            return StorageBucketUsage(
                id = id,
                group = group,
                bytes = bytes,
                itemCount = count,
                clearable = clearable,
            )
        }

        override suspend fun clear(): Long = if (clearable) clearDirectoryContents(dir) else 0L
    }

    @Test
    fun measureStorageReport_computesClaimedAndResidualOtherCacheWithoutDoubleCounting() =
        runTest(testDispatcher) {
            val cacheDir = tempFolder.newFolder("cache")
            val filesDir = tempFolder.newFolder("files")

            val subCacheDir = File(cacheDir, "online_subtitles").apply { mkdirs() }
            File(subCacheDir, "a.srt").writeBytes(ByteArray(100))

            val shaderCacheDir = File(cacheDir, "mpv_shaders").apply { mkdirs() }
            File(shaderCacheDir, "s.bin").writeBytes(ByteArray(250))

            val webViewCacheDir = File(cacheDir, "WebView/Default").apply { mkdirs() }
            File(webViewCacheDir, "entry").writeBytes(ByteArray(310))

            val residualDir = File(cacheDir, "http_tmp").apply { mkdirs() }
            File(residualDir, "blob.tmp").writeBytes(ByteArray(40))

            val extSubDir = File(filesDir, "external_subtitles").apply { mkdirs() }
            File(extSubDir, "deadbeef.srt").writeBytes(ByteArray(500))

            val shadersDir = File(filesDir, "shaders/custom").apply { mkdirs() }
            File(shadersDir, "upscale.glsl").writeBytes(ByteArray(1024))

            val repo = DefaultAppCacheRepository(
                cacheDir = cacheDir,
                ioDispatcher = testDispatcher,
                providers = setOf(
                    fakeDirBucketProvider(
                        id = StorageBucketId.SUBTITLE_CACHE,
                        group = StorageBucketGroup.CACHE,
                        dir = subCacheDir,
                        claimedSubdirs = setOf("online_subtitles"),
                    ),
                    fakeDirBucketProvider(
                        id = StorageBucketId.SHADER_CACHE,
                        group = StorageBucketGroup.CACHE,
                        dir = shaderCacheDir,
                        claimedSubdirs = setOf("mpv_shaders"),
                    ),
                    fakeDirBucketProvider(
                        id = StorageBucketId.BROWSER_CACHE,
                        group = StorageBucketGroup.CACHE,
                        dir = File(cacheDir, "WebView"),
                        claimedSubdirs = setOf("WebView", "browser_favicons"),
                    ),
                    fakeDirBucketProvider(
                        id = StorageBucketId.EXTERNAL_SUBTITLES,
                        group = StorageBucketGroup.USER_DATA,
                        dir = extSubDir,
                    ),
                    fakeDirBucketProvider(
                        id = StorageBucketId.CUSTOM_SHADERS,
                        group = StorageBucketGroup.USER_DATA,
                        dir = shadersDir,
                        clearable = false,
                    ),
                ),
            )

            val report = repo.measureStorageReport()
            assertEquals(100L, report.bucket(StorageBucketId.SUBTITLE_CACHE)?.bytes)
            assertEquals(250L, report.bucket(StorageBucketId.SHADER_CACHE)?.bytes)
            assertEquals(310L, report.bucket(StorageBucketId.BROWSER_CACHE)?.bytes)
            assertEquals(40L, report.bucket(StorageBucketId.OTHER_CACHE)?.bytes)
            assertEquals(700L, report.totalCacheBytes)
            assertEquals(repo.measureCacheBytes(), report.totalCacheBytes)
            assertEquals(1524L, report.totalUserDataBytes)
        }

    @Test
    fun clearCache_preservesUserData_andClearBucketHandlesUserAndResidualBuckets() =
        runTest(testDispatcher) {
            val cacheDir = tempFolder.newFolder("cache")
            val filesDir = tempFolder.newFolder("files")

            val subCacheDir = File(cacheDir, "online_subtitles").apply { mkdirs() }
            File(subCacheDir, "a.srt").writeBytes(ByteArray(120))

            val residualFile = File(cacheDir, "misc.tmp").apply { writeBytes(ByteArray(30)) }

            val extSubDir = File(filesDir, "external_subtitles").apply { mkdirs() }
            val extFile = File(extSubDir, "kept.srt").apply { writeBytes(ByteArray(400)) }

            val shadersDir = File(filesDir, "shaders/custom").apply { mkdirs() }
            val shaderFile = File(shadersDir, "kept.glsl").apply { writeBytes(ByteArray(800)) }

            val repo = DefaultAppCacheRepository(
                cacheDir = cacheDir,
                ioDispatcher = testDispatcher,
                providers = setOf(
                    fakeDirBucketProvider(
                        id = StorageBucketId.SUBTITLE_CACHE,
                        group = StorageBucketGroup.CACHE,
                        dir = subCacheDir,
                        claimedSubdirs = setOf("online_subtitles"),
                    ),
                    fakeDirBucketProvider(
                        id = StorageBucketId.EXTERNAL_SUBTITLES,
                        group = StorageBucketGroup.USER_DATA,
                        dir = extSubDir,
                        clearable = true,
                    ),
                    fakeDirBucketProvider(
                        id = StorageBucketId.CUSTOM_SHADERS,
                        group = StorageBucketGroup.USER_DATA,
                        dir = shadersDir,
                        clearable = false,
                    ),
                ),
            )

            val freedCache = repo.clearCache()
            assertEquals(150L, freedCache)
            assertEquals(0L, repo.measureCacheBytes())
            assertFalse(residualFile.exists())
            // User data must NEVER be removed by clearCache().
            assertTrue(extFile.isFile)
            assertTrue(shaderFile.isFile)

            // Non-clearable bucket returns 0 and stays intact.
            assertEquals(0L, repo.clearBucket(StorageBucketId.CUSTOM_SHADERS))
            assertTrue(shaderFile.isFile)

            // Explicitly clearing EXTERNAL_SUBTITLES removes it.
            assertEquals(400L, repo.clearBucket(StorageBucketId.EXTERNAL_SUBTITLES))
            assertFalse(extFile.exists())

            val finalReport = repo.measureStorageReport()
            assertNull(finalReport.bucket(StorageBucketId.OTHER_CACHE))
            assertEquals(0L, finalReport.totalCacheBytes)
            assertEquals(800L, finalReport.totalUserDataBytes)
        }
}
