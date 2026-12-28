package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceAsrModelCatalogHfTest {

    @Test
    fun everyAsrModelDeclaresHuggingFaceFilesWithMirrorFirst() {
        OnDeviceAsrModelCatalog.models.forEach { spec ->
            val repo = requireNotNull(spec.hfRepo) { "${spec.id} missing hfRepo" }
            assertTrue("${spec.id} has no hfFiles", spec.hfFiles.isNotEmpty())
            assertTrue("${spec.id} lacks tokens/tokenizer", spec.hfFiles.any {
                it.endsWith("tokens.txt") || it.startsWith("tokenizer/")
            })
            spec.hfFiles.forEach { path ->
                assertEquals(
                    listOf(
                        "https://hf-mirror.com/$repo/resolve/main/$path",
                        "https://huggingface.co/$repo/resolve/main/$path",
                    ),
                    spec.hfFileUrls(path),
                )
            }
        }
    }

    @Test
    fun archiveCandidatesAndSileroKeepMirrorFirstOrdering() {
        OnDeviceAsrModelCatalog.models.forEach { spec ->
            assertTrue(spec.candidateUrls.last().startsWith("https://github.com/"))
        }
        assertTrue(
            OnDeviceAsrModelCatalog.SILERO_VAD_CANDIDATE_URLS.last()
                .startsWith("https://raw.githubusercontent.com/"),
        )
    }
}
