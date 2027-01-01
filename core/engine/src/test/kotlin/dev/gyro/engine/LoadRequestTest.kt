package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.net.TestUri
import android.view.Surface
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.media.DefaultMediaResourceResolver
import dev.gyro.engine.model.PlaybackState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Load requests: what reaches mpv, when, and what happens to a request that never gets there.
 */
class LoadRequestTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine

    @Before
    fun setUp() {
        val filesDir: File = tempFolder.newFolder()
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        fakeBridge = FakeMpvNativeBridge()
        engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge,
            resolver = DefaultMediaResourceResolver(testContext)
        )
        engine.warmUp()
    }

    private fun loadfileCommands(): List<List<String>> =
        fakeBridge.commands.filter { it.firstOrNull() == "loadfile" }

    @Test
    fun requestWithoutSurfaceWaitsForOne() {
        engine.load("file:///tmp/movie.mp4")

        assertTrue("nothing may reach mpv before a surface exists", loadfileCommands().isEmpty())

        engine.attachSurface(Surface(SurfaceTexture(0)))

        val loadfile = loadfileCommands().single()
        assertEquals("file:///tmp/movie.mp4", loadfile[1])
    }

    @Test
    fun loadfileWaitsForRenderContextToBeReady() {
        // gpu-next creates its context asynchronously and slowly (20+ms). Dispatching loadfile after attach but before the context is ready
        // makes mpv's vo initialization fail and rearm retry -- and that retry is the black flash when entering the player.
        fakeBridge.renderContextReady = false
        engine.load("file:///tmp/movie.mp4")
        engine.attachSurface(Surface(SurfaceTexture(0)))

        assertTrue(
            "loadfile must not reach mpv while the render context is still being created",
            loadfileCommands().isEmpty()
        )

        // Simulate native's RENDER_BACKEND event.
        engine.loadCoordinator.onRenderContextReady()

        val loadfile = loadfileCommands().single()
        assertEquals("file:///tmp/movie.mp4", loadfile[1])
    }

    @Test
    fun detachedSurfaceMustNotFlushQueuedLoad() {
        // The wait state belongs to one surface attachment: after detach, even if RENDER_BACKEND arrives late it must not dispatch the queued source
        // to an mpv without vo, otherwise a misattributed playback error card appears.
        fakeBridge.renderContextReady = false
        engine.load("file:///tmp/movie.mp4")
        val surface = Surface(SurfaceTexture(0))
        engine.attachSurface(surface)
        engine.detachSurface(surface)

        engine.loadCoordinator.onRenderContextReady()

        assertTrue(
            "a detached surface must keep the queued load parked",
            loadfileCommands().isEmpty()
        )
    }

    @Test
    fun resumePositionRidesTheLoadfile() {
        engine.load("file:///tmp/movie.mp4", startPositionMs = 12_000L)
        engine.attachSurface(Surface(SurfaceTexture(0)))

        val loadfile = loadfileCommands().single()
        // <url> <flags> <index> <options>: the index must be present or mpv rejects the command.
        assertEquals("0", loadfile[3])
        assertTrue(loadfile[4].startsWith("start=+12.000"))
    }

    @Test
    fun replacingAQueuedRequestIssuesOnlyTheLastOne() {
        engine.load("file:///tmp/first.mp4")
        engine.load("file:///tmp/second.mp4")
        engine.attachSurface(Surface(SurfaceTexture(0)))

        val loadfile = loadfileCommands().single()
        assertEquals("file:///tmp/second.mp4", loadfile[1])
    }

    @Test(timeout = 10_000)
    fun unresolvableContentUriEndsInError() {
        engine.load(TestUri("content://media/external/video/1"))

        runBlocking {
            withTimeout(5_000) {
                engine.playbackState.first { it == PlaybackState.ERROR }
            }
        }
    }

    @Test
    fun rapidConsecutiveLoadsIncrementEpochMonotonically() {
        val initialEpoch = fakeBridge.currentEpoch()
        engine.load("file:///tmp/ep1.mp4")
        val epoch1 = fakeBridge.currentEpoch()
        assertTrue("Epoch must increment on load", epoch1 > initialEpoch)

        engine.load("file:///tmp/ep2.mp4")
        val epoch2 = fakeBridge.currentEpoch()
        assertTrue("Epoch must increment again on next load", epoch2 > epoch1)

        engine.load("file:///tmp/ep3.mp4")
        val epoch3 = fakeBridge.currentEpoch()
        assertTrue("Epoch must increment monotonically", epoch3 > epoch2)
    }

    @Test
    fun rapidConsecutiveLoadsWithoutSurfaceDiscardsOlderEpochs() {
        // Issue 5 loads in rapid succession before surface is attached
        for (i in 1..5) {
            engine.load("file:///tmp/ep$i.mp4")
        }
        val latestEpoch = fakeBridge.currentEpoch()

        // Now attach surface
        engine.attachSurface(Surface(SurfaceTexture(0)))

        // Only the final request (ep5) should be submitted to mpv!
        val commands = loadfileCommands()
        assertEquals(1, commands.size)
        assertEquals("file:///tmp/ep5.mp4", commands.single()[1])
        assertEquals(latestEpoch, fakeBridge.currentEpoch())
    }

    @Test
    fun httpHeadersApplyToLoadAndResetOnSubsequentLoad() {
        engine.attachSurface(Surface(SurfaceTexture(0)))
        engine.load(
            uri = TestUri("https://cdn.example.com/video.mp4"),
            httpHeaders = linkedMapOf(
                "User-Agent" to "CustomAgent/2.0",
                "Referer" to "https://player.example.com/",
                "Cookie" to "sid=abc,123",
                "X-Token" to "xyz",
            ),
        )

        assertEquals("CustomAgent/2.0", fakeBridge.properties["user-agent"])
        assertEquals("https://player.example.com/", fakeBridge.properties["referrer"])
        val cookieLine = "Cookie: sid=abc,123"
        val tokenLine = "X-Token: xyz"
        val expectedFields = "%${cookieLine.toByteArray().size}%$cookieLine,%${tokenLine.toByteArray().size}%$tokenLine"
        assertEquals(expectedFields, fakeBridge.properties["http-header-fields"])

        engine.load(uri = TestUri("https://cdn.example.com/plain.mp4"))

        assertEquals("GyroPlayer/1.0 (Android; Linux)", fakeBridge.properties["user-agent"])
        assertEquals("", fakeBridge.properties["referrer"])
        assertEquals("", fakeBridge.properties["http-header-fields"])
    }

    @Test
    fun forceMediaTitleOnlyForcedForExplicitOrExtractedUrlTitles() {
        engine.attachSurface(Surface(SurfaceTexture(0)))

        engine.load(uri = TestUri("https://cdn.example.com/download"))
        assertEquals("", fakeBridge.properties["force-media-title"])
        assertEquals("download", engine.mediaTitle.value)

        engine.load(uri = TestUri("https://cdn.example.com/download?filename=Movie.mkv"))
        assertEquals("Movie.mkv", fakeBridge.properties["force-media-title"])
        assertEquals("Movie.mkv", engine.mediaTitle.value)
    }
}
