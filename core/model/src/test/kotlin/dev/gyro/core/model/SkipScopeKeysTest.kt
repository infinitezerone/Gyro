package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipScopeKeysTest {

    private val safEpisode1 =
        "content://com.android.externalstorage.documents/document/" +
            "primary%3AAnime%2FShow%20S1%2Fep01.mkv"
    private val safEpisode2 =
        "content://com.android.externalstorage.documents/document/" +
            "primary%3AAnime%2FShow%20S1%2Fep02.mkv"

    @Test
    fun `saf siblings in one folder share a series key`() {
        val first = SkipScopeKeys.series(safEpisode1, "Show S1")
        val second = SkipScopeKeys.series(safEpisode2, "Show S1")

        assertEquals(first, second)
        assertEquals("series:primary%3AAnime/Show%20S1", first)
    }

    @Test
    fun `file and remote uris resolve to their parent path`() {
        assertEquals(
            "series:/storage/emulated/0/Anime/Show S1",
            SkipScopeKeys.series("/storage/emulated/0/Anime/Show S1/ep01.mkv", "Show S1"),
        )
        assertEquals(
            "series:/storage/emulated/0/Anime/Show S1",
            SkipScopeKeys.series("file:///storage/emulated/0/Anime/Show S1/ep01.mkv", "ignored"),
        )
        assertEquals(
            "series:smb://nas/media/Anime/Show%20S1",
            SkipScopeKeys.series("smb://nas/media/Anime/Show%20S1/ep01.mkv", "ignored"),
        )
    }

    @Test
    fun `trailing slash and query string do not change the key`() {
        val plain = SkipScopeKeys.series("/media/Anime/S1/ep01.mkv", "S1")
        val withQuery = SkipScopeKeys.series("/media/Anime/S1/ep01.mkv?token=abc", "S1")
        val withSlash = SkipScopeKeys.series("/media/Anime/S1/", "S1")

        assertEquals(plain, withQuery)
        assertEquals(plain, withSlash)
    }

    @Test
    fun `a file without a parent falls back to the folder name`() {
        val flat = SkipScopeKeys.series("primary%3Aep01.mkv", "Show S1")
        assertEquals("series:folder:Show S1", flat)
    }

    @Test
    fun `media store entries group by bucket name instead of the virtual media path`() {
        val first = SkipScopeKeys.series("content://media/external/video/media/101", "Anime S1")
        val second = SkipScopeKeys.series("content://media/external/video/media/102", "Anime S1")
        val other = SkipScopeKeys.series("content://media/external/video/media/103", "Movies")

        // Entries in the same bucket must share the series key and never fall into the shared content://media/... virtual directory.
        assertEquals("series:folder:Anime S1", first)
        assertEquals(first, second)
        assertNotEquals(first, other)
    }

    @Test
    fun `an explicit folder key from the source wins over uri derivation`() {
        // MediaStore only has the leaf folder name and the uri carries no directory; the only way to tell same-named subfolders apart is the key from the data source.
        val showOne = SkipScopeKeys.series(
            uriString = "content://media/external/video/media/101",
            folderName = "S1",
            folderKey = "ms:Anime/Show1/S1",
        )
        val showTwo = SkipScopeKeys.series(
            uriString = "content://media/external/video/media/102",
            folderName = "S1",
            folderKey = "ms:Anime/Show2/S1",
        )

        assertEquals("series:ms:Anime/Show1/S1", showOne)
        assertNotEquals(showOne, showTwo)
    }

    @Test
    fun `a blank folder key falls back to uri derivation`() {
        assertEquals(
            "series:primary%3AAnime/Show%20S1",
            SkipScopeKeys.series(safEpisode1, "Show S1", folderKey = " "),
        )
    }

    @Test
    fun `a file with neither parent nor folder name has no series scope`() {
        // With no usable folder identity no calibration scope is created: better to fall back to chapters/global than degrade into a shared empty key.
        assertNull(SkipScopeKeys.series("primary%3Aep01.mkv", " "))
        assertNull(SkipScopeKeys.series("primary%3Aep01.mkv", ""))
    }

    @Test
    fun `empty or inverted ranges are not valid`() {
        assertFalse(SkipRange(0L, 0L).isValid)
        assertFalse(SkipRange(90_000L, 90_000L).isValid)
        assertFalse(SkipRange(90_000L, 60_000L).isValid)
        assertFalse(SkipRange(-1L, 60_000L).isValid)
        assertNull(SkipRange.of(90_000L, 60_000L))
        assertNull(SkipRange.of(0L, 0L))

        val intro = SkipRange(72_000L, 162_000L)
        assertTrue(intro.isValid)
        assertEquals(90_000L, intro.lengthMs)
        assertTrue(intro.contains(72_000L))
        assertTrue(intro.contains(161_999L))
        assertFalse(intro.contains(162_000L))
        assertFalse(intro.contains(71_999L))
    }
}
