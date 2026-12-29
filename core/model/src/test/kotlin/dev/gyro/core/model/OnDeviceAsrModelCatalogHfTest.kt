package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceAsrModelCatalogHfTest {
    private val sha256Pattern = Regex("^[0-9a-f]{64}$")
    private val commitPattern = Regex("^[0-9a-f]{40}$")

    @Test
    fun everyAsrModelDeclaresPinnedHuggingFaceFilesWithMirrorFirst() {
        OnDeviceAsrModelCatalog.models.forEach { spec ->
            val repo = requireNotNull(spec.hfRepo) { "${spec.id} missing hfRepo" }
            val commit = requireNotNull(spec.hfCommit) { "${spec.id} missing hfCommit" }
            assertTrue("${spec.id} invalid hfCommit", commitPattern.matches(commit))
            assertTrue("${spec.id} invalid archiveSha256", sha256Pattern.matches(spec.archiveSha256))
            assertTrue("${spec.id} has no hfFiles", spec.hfFiles.isNotEmpty())
            assertTrue("${spec.id} lacks tokens/tokenizer", spec.hfFiles.any {
                it.path.endsWith("tokens.txt") || it.path.startsWith("tokenizer/")
            })
            spec.hfFiles.forEach { file ->
                assertTrue("${spec.id} invalid size for ${file.path}", file.sizeBytes > 0L)
                assertTrue("${spec.id} invalid sha for ${file.path}", sha256Pattern.matches(file.sha256))
                assertEquals(
                    listOf(
                        "https://hf-mirror.com/$repo/resolve/$commit/${file.path}",
                        "https://huggingface.co/$repo/resolve/$commit/${file.path}",
                    ),
                    spec.hfFileUrls(file.path),
                )
            }
        }
    }

    @Test
    fun archiveAndSileroCandidatesKeepMirrorFirstOrdering() {
        OnDeviceAsrModelCatalog.models.forEach { spec ->
            assertTrue(spec.candidateUrls.last().startsWith("https://github.com/"))
        }
        assertTrue(
            OnDeviceAsrModelCatalog.SILERO_VAD_CANDIDATE_URLS.last()
                .startsWith("https://raw.githubusercontent.com/"),
        )
    }

    @Test
    fun translationModelPinsCommitAndSha256() {
        val pinnedSegment = Regex("/resolve/[0-9a-f]{40}/")
        OnDeviceTranslationModelCatalog.models.forEach { spec ->
            assertTrue(sha256Pattern.matches(spec.sha256))
            assertTrue(spec.downloadUrl.contains(pinnedSegment))
            assertTrue(spec.mirrorUrl.contains(pinnedSegment))
        }
    }
}
